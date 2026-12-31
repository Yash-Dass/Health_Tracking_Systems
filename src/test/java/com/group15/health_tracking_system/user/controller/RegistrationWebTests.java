package com.group15.health_tracking_system.user.controller;

import com.group15.health_tracking_system.user.repository.UserRepository;
import com.group15.health_tracking_system.user.repository.ProviderVerificationRepository;
import com.group15.health_tracking_system.user.entity.VerificationStatus;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import static org.junit.jupiter.api.Assertions.*;
import static org.hamcrest.Matchers.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@Transactional
class RegistrationWebTests {
    @TempDir static Path uploads;
    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry config) {
        config.add("app.licence.directory", () -> uploads.resolve("licences").toString());
    }
    @Autowired WebApplicationContext context;
    @Autowired UserRepository users;
    @Autowired ProviderVerificationRepository licences;
    MockMvc mvc;
    static final String ADDRESS = "trial+one@example.test";
    static final String PHRASE = "a silver feather by the lake";

    @BeforeEach void init() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    private MockMultipartHttpServletRequestBuilder signup(String role, String email, String pw, String confirm) {
        var r = multipart("/register");
        r.param("firstName", "Sam").param("lastName", "Lee").param("role", role).param("email", email)
                .param("password", pw).param("confirmPassword", confirm).with(csrf());
        return r;
    }
    private MockMultipartHttpServletRequestBuilder signup(String role) {
        return signup(role, ADDRESS, PHRASE, PHRASE);
    }
    private MockMultipartFile pdf() {
        return new MockMultipartFile("licenceFile", "sample.PDF", "application/octet-stream",
                "%PDF-1.7\nTest fixture\n%%EOF".getBytes());
    }

    @Test void initialFormDoesNotOfferLicence() throws Exception {
        mvc.perform(get("/register")).andExpect(status().isOk())
                .andExpect(content().string(containsString("id=\"licence-group\" hidden")))
                .andExpect(content().string(containsString("disabled=\"disabled\"")));
    }

    @Test void publicSignupRequiresCsrf() throws Exception {
        mvc.perform(post("/register").param("email", ADDRESS)).andExpect(status().isForbidden());
        assertFalse(users.existsByEmailIgnoreCase(ADDRESS));
    }

    @ParameterizedTest @ValueSource(strings = {"", "ADMIN", "NOT_A_ROLE"})
    void onlyDesignatedRolesAreAccepted(String role) throws Exception {
        mvc.perform(signup(role)).andExpect(view().name("auth/register"))
                .andExpect(model().attributeHasFieldErrors("registrationRequest", "role"));
        assertFalse(users.existsByEmailIgnoreCase(ADDRESS));
    }

    @ParameterizedTest @ValueSource(strings = {"", "abc", "abc@localhost", "a@-host.com", "a@site.", "a..b@site.org",
            "a@site.c", "x@one.org,other@two.org", "a@bad..org", "a b@example.com", "a@x.io\r\nBcc:test@example.com"})
    void malformedEmailRejectedOnDirectPost(String input) throws Exception {
        long before = users.count();
        mvc.perform(signup("PATIENT", input, PHRASE, PHRASE))
                .andExpect(model().attributeHasFieldErrors("registrationRequest", "email"))
                .andExpect(content().string(not(containsString(PHRASE))));
        assertEquals(before, users.count());
    }

    @ParameterizedTest @ValueSource(strings = {"", "short", "12345678901234", "password12345678",
            "aaaaaaaaaaaaaaaaaaaa", ADDRESS, "bad\ncontrol characters", "1234567890123456789012345678901234567890123456789012345678901234567890123",
            "🚀🚀🚀🚀🚀🚀🚀🚀🚀🚀🚀🚀🚀🚀🚀🚀🚀🚀⭐"})
    void weakAndOversizedPasswordsAreRejected(String pw) throws Exception {
        mvc.perform(signup("PATIENT", ADDRESS, pw, pw))
                .andExpect(model().attributeHasFieldErrors("registrationRequest", "password"));
        assertFalse(users.existsByEmailIgnoreCase(ADDRESS));
    }

    @Test void mismatchedPasswordsAreNeverReflected() throws Exception {
        mvc.perform(signup("PATIENT", ADDRESS, PHRASE, "a different phrase"))
                .andExpect(model().attributeHasFieldErrors("registrationRequest", "confirmPassword"))
                .andExpect(content().string(not(containsString(PHRASE))))
                .andExpect(content().string(not(containsString("a different phrase"))));
        assertFalse(users.existsByEmailIgnoreCase(ADDRESS));
    }

    @Test void patientNeedsNoFileAndCannotSubmitOne() throws Exception {
        mvc.perform(signup("PATIENT").file(pdf())).andExpect(view().name("auth/register"))
                .andExpect(model().attributeHasFieldErrors("registrationRequest", "role"));
        assertFalse(users.existsByEmailIgnoreCase(ADDRESS));
        mvc.perform(signup("PATIENT", " Trial+One@Example.Test ", PHRASE, PHRASE))
                .andExpect(redirectedUrl("/login?registered"));
        var patient = users.findByEmailIgnoreCase(ADDRESS).orElseThrow();
        assertEquals(ADDRESS, patient.getEmail());
        assertTrue(licences.findByProvider_Id(patient.getId()).isEmpty());
        mvc.perform(signup("PATIENT")).andExpect(model().attributeHasFieldErrors("registrationRequest","email"));
    }

    @Test void providerRequiresFileAndKeepsRoleAfterError() throws Exception {
        mvc.perform(signup("PROVIDER")).andExpect(view().name("auth/register"))
                .andExpect(model().attributeExists("licenceError"))
                .andExpect(model().attribute("providerSelected", true))
                .andExpect(content().string(not(containsString("id=\"licence-group\" hidden"))));
        assertFalse(users.existsByEmailIgnoreCase(ADDRESS));
    }

    @Test void providerCreatesPendingReviewAndUsesServerFileType() throws Exception {
        mvc.perform(signup("PROVIDER").file(pdf())).andExpect(redirectedUrl("/login?verificationPending"));
        var provider = users.findByEmailIgnoreCase(ADDRESS).orElseThrow();
        var review = licences.findByProvider_Id(provider.getId()).orElseThrow();
        assertEquals(VerificationStatus.PENDING, review.getStatus());
        assertEquals("application/pdf", review.getFileType());
        assertTrue(Files.exists(Path.of(review.getFilePath())));
    }

    @Test void rejectsMultipleDocuments() throws Exception {
        mvc.perform(signup("PROVIDER").file(pdf()).file(pdf()))
                .andExpect(model().attributeHasFieldErrors("registrationRequest", "role"));
        assertFalse(users.existsByEmailIgnoreCase(ADDRESS));
    }

    @ParameterizedTest @ValueSource(strings = {"empty.pdf", "mismatch.png", "../test.pdf", "bad.txt", "fake.pdf", "huge.jpg"})
    void invalidFileDoesNotCreateAccount(String name) throws Exception {
        byte[] bytes = switch (name) {
            case "empty.pdf" -> new byte[0];
            case "huge.jpg" -> new byte[10 * 1024 * 1024 + 1];
            case "fake.pdf" -> "ordinary text".getBytes();
            default -> pdf().getBytes();
        };
        mvc.perform(signup("PROVIDER").file(new MockMultipartFile("licenceFile",name,"application/pdf",bytes)))
                .andExpect(model().attributeExists("licenceError"));
        assertFalse(users.existsByEmailIgnoreCase(ADDRESS));
    }
}

package com.group15.health_tracking_system.user.controller;

import com.group15.health_tracking_system.user.repository.UserRepository;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {"app.registration.local=false", "app.registration.from=signup@example.test"})
@Transactional
class RegistrationEmailTests {
    @MockitoBean JavaMailSender sender;
    @Autowired WebApplicationContext context;
    @Autowired UserRepository users;
    private MockMvc mvc;
    private final MockHttpSession session = new MockHttpSession();

    @BeforeEach void init() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    private String request(String address) throws Exception {
        mvc.perform(post("/register/email").session(session).with(csrf()).param("email", address))
                .andExpect(redirectedUrl("/register"));
        var message = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(sender).send(message.capture());
        assertArrayEquals(new String[]{address}, message.getValue().getTo());
        var code = Pattern.compile("\\b\\d{8}\\b").matcher(message.getValue().getText());
        assertTrue(code.find());
        assertFalse(users.existsByEmailIgnoreCase(address));
        mvc.perform(get("/register").session(session)).andExpect(view().name("auth/verify-email"))
                .andExpect(content().string(not(containsString(code.group()))));
        return code.group();
    }

    private void confirm(MockHttpSession client, String code) throws Exception {
        mvc.perform(post("/register/verify").with(csrf()).session(client).param("code", code))
                .andExpect(redirectedUrl("/register"));
    }

    private void submit(MockHttpSession client, String address, String target) throws Exception {
        mvc.perform(post("/register").with(csrf()).session(client)
                        .param("role","PATIENT").param("email",address)
                        .param("firstName","Test").param("lastName","Patient")
                        .param("password","kite and paper lanterns").param("confirmPassword","kite and paper lanterns"))
                .andExpect(redirectedUrl(target));
    }

    @Test void directSubmissionsAndCrossSessionCodesCannotCreateAnAccount() throws Exception {
        String email = "book@example.test";
        submit(session, email, "/register");
        String code = request(email);
        var another = new MockHttpSession();
        confirm(another, code);
        submit(another, email, "/register");
        assertFalse(users.existsByEmailIgnoreCase(email));
        confirm(session, code);
        mvc.perform(get("/register").session(session)).andExpect(view().name("auth/register"));
        submit(session, email, "/login?registered");
        assertTrue(users.existsByEmailIgnoreCase(email));
        confirm(session, code);
        mvc.perform(get("/register").session(session)).andExpect(view().name("auth/verify-email"));
    }

    @Test void changingEmailRequiresNewProof() throws Exception {
        confirm(session, request("fern@example.test"));
        submit(session, "someoneelse@example.test", "/register");
        assertFalse(users.existsByEmailIgnoreCase("someoneelse@example.test"));
        assertFalse(users.existsByEmailIgnoreCase("fern@example.test"));
    }

    @Test void invalidAndRepeatedRequestsAreNotSent() throws Exception {
        mvc.perform(post("/register/email").with(csrf()).session(session).param("email", "bad@localhost"))
                .andExpect(flash().attributeExists("problem"));
        verifyNoInteractions(sender);
        request("leaf@example.test");
        mvc.perform(post("/register/email").with(csrf()).session(session).param("email", "LEAF@example.test"))
                .andExpect(flash().attributeExists("problem"));
        verify(sender, times(1)).send(any(SimpleMailMessage.class));
    }

    @Test void failedDeliveryNeverCreatesAccount() throws Exception {
        doThrow(new MailSendException("unavailable")).when(sender).send(any(SimpleMailMessage.class));
        String address = "undelivered@example.test";
        mvc.perform(post("/register/email").session(session).with(csrf()).param("email",address))
                .andExpect(flash().attributeExists("problem"));
        confirm(session, "00000000");
        submit(session, address, "/register");
        assertFalse(users.existsByEmailIgnoreCase(address));
    }
}

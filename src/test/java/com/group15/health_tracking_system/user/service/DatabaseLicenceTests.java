package com.group15.health_tracking_system.user.service;

import com.group15.health_tracking_system.user.entity.Role;
import com.group15.health_tracking_system.user.entity.User;
import com.group15.health_tracking_system.user.repository.UserRepository;
import jakarta.persistence.EntityManager;
import java.nio.charset.StandardCharsets;
import java.util.Random;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.transaction.annotation.Transactional;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties = "app.licence.database=true")
@Transactional
class DatabaseLicenceTests {
    @Autowired UserRepository users;
    @Autowired EntityManager em;
    @Autowired ProviderVerificationService service;

    private MockMultipartFile pdf(int size) {
        byte[] bytes = new byte[size];
        new Random(23).nextBytes(bytes);
        byte[] header = "%PDF-1.7\n".getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(header, 0, bytes, 0, header.length);
        return new MockMultipartFile("licenceFile", "sample.pdf", "application/pdf", bytes);
    }

    private void reloadAndCheck(Long id, MockMultipartFile sample, int expectedParts) throws Exception {
        em.flush();
        em.clear();
        Number count = (Number) em.createNativeQuery(
                "select count(*) from provider_licence_parts where verification_id = ?1")
                .setParameter(1, id).getSingleResult();
        assertEquals(expectedParts, count.intValue());
        assertArrayEquals(sample.getBytes(), service.loadLicenceFile(id).getContentAsByteArray());
    }

    @Test void maximumSizeUploadAndSmallerReplacementSurviveReload() throws Exception {
        var provider = users.save(new User("Test", "Provider", "doc@example.test", "sample", Role.PROVIDER));
        var sample = pdf(10 * 1024 * 1024);
        Long id = service.uploadLicence(provider, sample).getId();
        reloadAndCheck(id, sample, 10);

        var replacement = pdf(130);
        var update = service.uploadLicence(users.findById(provider.getId()).orElseThrow(), replacement);
        assertEquals(id, update.getId());
        reloadAndCheck(id, replacement, 1);
    }

    @Test void invalidReplacementCannotEraseTheOldDocument() throws Exception {
        var provider = users.save(new User("Test", "Provider", "keep@example.test", "sample", Role.PROVIDER));
        var sample = pdf(1024 * 1024 + 1);
        Long id = service.uploadLicence(provider, sample).getId();
        assertThrows(RegistrationRules.Invalid.class, () -> service.uploadLicence(provider, pdf(10 * 1024 * 1024 + 1)));
        reloadAndCheck(id, sample, 2);
    }
}

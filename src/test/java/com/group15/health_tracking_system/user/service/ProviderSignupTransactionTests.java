package com.group15.health_tracking_system.user.service;

import com.group15.health_tracking_system.user.dto.RegistrationRequest;
import com.group15.health_tracking_system.user.entity.Role;
import com.group15.health_tracking_system.user.repository.UserRepository;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
class ProviderSignupTransactionTests {
    @TempDir static Path temp;
    static Path directory() { return temp.resolve("provider"); }

    @DynamicPropertySource static void configure(DynamicPropertyRegistry properties) {
        properties.add("app.licence.directory", () -> directory().toString());
    }

    @Autowired UserService service;
    @Autowired UserRepository users;
    @Autowired PlatformTransactionManager transactions;

    private void create(String email) {
        var request = new RegistrationRequest();
        request.setEmail(email);
        request.setFirstName("Ava");
        request.setLastName("Lee");
        request.setRole(Role.PROVIDER);
        request.setPassword("a lantern by the ocean");
        request.setConfirmPassword(request.getPassword());
        service.register(request, new MockMultipartFile("licenceFile", "test.pdf", "application/pdf",
                "%PDF-1.7\nTest fixture\n%%EOF".getBytes()));
    }

    @Test void failedFileWriteRollsBackTheUser() throws Exception {
        String email = "filefailure@example.test";
        Files.deleteIfExists(directory());
        Files.writeString(directory(), "A file prevents creating the upload directory.");
        try {
            assertThrows(IllegalStateException.class, () -> create(email));
            assertFalse(users.existsByEmailIgnoreCase(email));
        } finally {
            Files.deleteIfExists(directory());
        }
    }

    @Test void databaseRollbackRemovesTheUploadedFile() throws Exception {
        String email = "rollback@example.test";
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            create(email);
            assertTrue(users.existsByEmailIgnoreCase(email));
            status.setRollbackOnly();
        });
        assertFalse(users.existsByEmailIgnoreCase(email));
        try (var entries = Files.list(directory())) {
            assertEquals(0L, entries.count());
        }
    }
}

package com.group15.health_tracking_system;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

import org.junit.jupiter.api.Test;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.mock.env.MockEnvironment;

import static org.junit.jupiter.api.Assertions.*;

class DatabaseConfigurationTests {
    // Read each source file explicitly. The test classpath shadows the main properties.
    private Properties config(String file) throws IOException {
        var properties = new Properties();
        try (var stream = Files.newInputStream(Path.of("src", file, "resources", "application.properties"))) {
            properties.load(stream);
        }
        return properties;
    }

    @Test
    void runtimeUsesEncryptedMysqlAndKeepsExistingData() throws IOException {
        var properties = config("main");
        String url = properties.getProperty("spring.datasource.url");
        assertTrue(url.startsWith("jdbc:mysql://"));
        assertTrue(url.contains("sslMode=REQUIRED"));
        assertFalse(url.contains("useSSL=false"));
        assertFalse(url.contains("allowPublicKeyRetrieval=true"));
        assertEquals("update", properties.getProperty("spring.jpa.hibernate.ddl-auto"));
    }

    @Test
    void testSettingsUseOnlyInMemoryH2() throws IOException {
        var properties = config("test");
        assertTrue(properties.getProperty("spring.datasource.url").startsWith("jdbc:h2:mem:"));
        assertEquals("org.h2.Driver", properties.getProperty("spring.datasource.driver-class-name"));
    }

    @Test
    void testStartupRejectsAnExternalDatasourceOverride() {
        try (var context = new GenericApplicationContext()) {
            context.setEnvironment(new MockEnvironment()
                    .withProperty("spring.datasource.url", "jdbc:mysql://localhost/health_tracking_system"));
            assertThrows(IllegalStateException.class, () -> new TestDatabaseGuard().initialize(context));
        }
    }

    @Test
    void testStartupRejectsPersistentPoolOverride() {
        try (var context = new GenericApplicationContext()) {
            context.setEnvironment(new MockEnvironment()
                    .withProperty("spring.datasource.url", "jdbc:h2:mem:test")
                    .withProperty("spring.datasource.hikari.jdbc-url", "jdbc:h2:file:./.healthtrack-demo/healthtrack"));
            assertThrows(IllegalStateException.class, () -> new TestDatabaseGuard().initialize(context));
        }
    }
}

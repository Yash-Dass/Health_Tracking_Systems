package com.group15.health_tracking_system;

import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;

/** Fail before Hibernate runs test schema creation against a non-test database. */
public final class TestDatabaseGuard implements ApplicationContextInitializer<ConfigurableApplicationContext> {
    @Override
    public void initialize(ConfigurableApplicationContext context) {
        var env = context.getEnvironment();
        String url = env.getProperty("spring.datasource.url", "");
        String poolUrl = env.getProperty("spring.datasource.hikari.jdbc-url", url);
        if (!url.startsWith("jdbc:h2:mem:") || !poolUrl.startsWith("jdbc:h2:mem:")) {
            throw new IllegalStateException(
                    "Tests require in-memory H2. Check src/test/resources/application.properties "
                    + "and clear external datasource overrides before running tests.");
        }
    }
}

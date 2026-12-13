package com.themis.engine;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Profile;

/**
 * Activates shared PostgreSQL 15 and Redis 7 Testcontainers across all {@link IntegrationTest}
 * suites when the {@code testcontainers} Spring profile is enabled (e.g. {@code mvn test -Ptestcontainers}).
 */
@TestConfiguration(proxyBeanMethods = false)
@Profile("testcontainers")
@Import(TestcontainersConfiguration.class)
public class TestcontainersProfileConfiguration {
}

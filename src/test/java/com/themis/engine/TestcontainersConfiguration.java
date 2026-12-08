package com.themis.engine;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Shared singleton Testcontainers configuration using Spring Boot {@link ServiceConnection}.
 * Containers are initialized once per JVM and reused across all integration test classes,
 * while {@code destroyMethod = ""} prevents Spring context refreshes from stopping shared instances.
 */
@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfiguration {

    public static final String POSTGRES_IMAGE_NAME = "postgres:15-alpine";
    public static final String REDIS_IMAGE_NAME = "redis:7-alpine";

    private static final DockerImageName POSTGRES_IMAGE = DockerImageName.parse(POSTGRES_IMAGE_NAME);
    private static final DockerImageName REDIS_IMAGE = DockerImageName.parse(REDIS_IMAGE_NAME);

    private static final PostgreSQLContainer<?> POSTGRES_CONTAINER =
        new PostgreSQLContainer<>(POSTGRES_IMAGE)
            .withDatabaseName("themis_db")
            .withUsername("postgres")
            .withPassword("test-password")
            .withReuse(true);

    @SuppressWarnings("resource")
    private static final GenericContainer<?> REDIS_CONTAINER =
        new GenericContainer<>(REDIS_IMAGE)
            .withExposedPorts(6379)
            .withReuse(true);

    @Bean(destroyMethod = "")
    @ServiceConnection
    public PostgreSQLContainer<?> postgresContainer() {
        return POSTGRES_CONTAINER;
    }

    @Bean(destroyMethod = "")
    @ServiceConnection(name = "redis")
    public GenericContainer<?> redisContainer() {
        return REDIS_CONTAINER;
    }

    public static PostgreSQLContainer<?> getSharedPostgresContainer() {
        return POSTGRES_CONTAINER;
    }

    public static GenericContainer<?> getSharedRedisContainer() {
        return REDIS_CONTAINER;
    }
}

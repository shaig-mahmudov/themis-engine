package com.themis.engine;

import org.junit.jupiter.api.Test;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;

import java.lang.reflect.Method;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class TestcontainersConfigurationTest {

    @Test
    void providesSharedSingletonPostgresAndRedisContainers() {
        TestcontainersConfiguration config = new TestcontainersConfiguration();

        PostgreSQLContainer<?> pg1 = config.postgresContainer();
        PostgreSQLContainer<?> pg2 = config.postgresContainer();
        GenericContainer<?> redis1 = config.redisContainer();
        GenericContainer<?> redis2 = config.redisContainer();

        assertSame(pg1, pg2);
        assertSame(pg1, TestcontainersConfiguration.getSharedPostgresContainer());
        assertSame(redis1, redis2);
        assertSame(redis1, TestcontainersConfiguration.getSharedRedisContainer());

        assertEquals("postgres:15-alpine", TestcontainersConfiguration.POSTGRES_IMAGE_NAME);
        assertEquals("redis:7-alpine", TestcontainersConfiguration.REDIS_IMAGE_NAME);
        assertEquals(List.of(6379), redis1.getExposedPorts());
        assertTrue(pg1.isShouldBeReused());
        assertTrue(redis1.isShouldBeReused());
    }

    @Test
    void declaresServiceConnectionAndSuppressesPrematureShutdown() throws NoSuchMethodException {
        Method postgresMethod = TestcontainersConfiguration.class.getDeclaredMethod("postgresContainer");
        Method redisMethod = TestcontainersConfiguration.class.getDeclaredMethod("redisContainer");

        assertNotNull(postgresMethod.getAnnotation(ServiceConnection.class));
        assertNotNull(redisMethod.getAnnotation(ServiceConnection.class));
        assertEquals("redis", redisMethod.getAnnotation(ServiceConnection.class).name());

        assertEquals("", postgresMethod.getAnnotation(Bean.class).destroyMethod());
        assertEquals("", redisMethod.getAnnotation(Bean.class).destroyMethod());
    }
}

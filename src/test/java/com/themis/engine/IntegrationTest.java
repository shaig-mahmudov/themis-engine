package com.themis.engine;

import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Shared Spring Boot integration test meta-annotation ensuring all integration test
 * classes reuse the exact same cached Spring ApplicationContext and container connections.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersProfileConfiguration.class)
public @interface IntegrationTest {

    /**
     * Marks a non-transactional integration test so Flyway clean/migrate resets the database
     * before each test method.
     */
    @Target(ElementType.TYPE)
    @Retention(RetentionPolicy.RUNTIME)
    @ExtendWith(FlywayDatabaseResetExtension.class)
    @interface ResetDatabase {
    }
}

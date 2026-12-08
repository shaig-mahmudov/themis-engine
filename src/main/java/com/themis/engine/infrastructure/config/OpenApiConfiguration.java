package com.themis.engine.infrastructure.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Configures OpenAPI 3 metadata and the X-API-KEY authentication scheme for Swagger UI.
 */
@Configuration
public class OpenApiConfiguration {

    public static final String API_KEY_SCHEME = "ApiKeyAuth";

    @Bean
    public OpenAPI themisOpenApi() {
        return new OpenAPI()
            .info(new Info()
                .title("Themis Engine API")
                .version("0.0.1-SNAPSHOT")
                .description("Pathfinder First Edition rules, character, combat, and encounter engine API."))
            .addSecurityItem(new SecurityRequirement().addList(API_KEY_SCHEME))
            .components(new Components()
                .addSecuritySchemes(API_KEY_SCHEME, new SecurityScheme()
                    .name("X-API-KEY")
                    .type(SecurityScheme.Type.APIKEY)
                    .in(SecurityScheme.In.HEADER)
                    .description("API key required for all /api/** and protected actuator endpoints.")));
    }
}

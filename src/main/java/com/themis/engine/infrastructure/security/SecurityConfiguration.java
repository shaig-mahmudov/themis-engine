package com.themis.engine.infrastructure.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;

import java.time.Duration;
import java.util.List;

@Configuration
@EnableWebSecurity
public class SecurityConfiguration {

    @Value("${themis.api-key}")
    private String apiKey;

    @Value("#{'${themis.cors.allowed-origins}'.split(',')}")
    private List<String> allowedOrigins;

    @Value("${themis.rate-limit.trust-forwarded-headers:false}")
    private boolean trustForwardedHeaders;

    @Value("${themis.rate-limit.trusted-proxy-hops:1}")
    private int trustedProxyHops;

    @Value("${themis.rate-limit.max-clients:10000}")
    private int maxRateLimitClients;

    @Value("${themis.rate-limit.capacity:100}")
    private int rateLimitCapacity;

    @Value("${themis.rate-limit.refill-period:1m}")
    private Duration rateLimitRefillPeriod;

    @Value("${themis.rate-limit.store:memory}")
    private String rateLimitStore;

    @Value("${themis.openapi.enabled:true}")
    private boolean openApiEnabled;

    @Bean
    public RateLimitBackend rateLimitBackend(ObjectProvider<StringRedisTemplate> redisTemplateProvider) {
        InMemoryRateLimitBackend localFallback = new InMemoryRateLimitBackend(
            maxRateLimitClients,
            rateLimitCapacity,
            rateLimitRefillPeriod
        );
        if ("redis".equalsIgnoreCase(rateLimitStore)) {
            StringRedisTemplate redisTemplate = redisTemplateProvider.getIfAvailable();
            if (redisTemplate == null) {
                throw new IllegalStateException("themis.rate-limit.store=redis requires a configured StringRedisTemplate");
            }
            return new RedisRateLimitBackend(redisTemplate, localFallback, rateLimitCapacity, rateLimitRefillPeriod);
        }
        if (!"memory".equalsIgnoreCase(rateLimitStore)) {
            throw new IllegalStateException("Unsupported themis.rate-limit.store value: " + rateLimitStore);
        }
        return localFallback;
    }

    @Bean
    public SecurityFilterChain securityFilterChain(
        HttpSecurity http,
        RateLimitBackend rateLimitBackend,
        ObjectMapper objectMapper
    ) throws Exception {
        List<String> corsOrigins = allowedOrigins.stream().map(String::trim).filter(origin -> !origin.isBlank()).toList();
        if (corsOrigins.isEmpty() || corsOrigins.contains("*")) {
            throw new IllegalStateException("Configure an explicit THEMIS_CORS_ALLOWED_ORIGINS allowlist");
        }

        http
            .csrf(AbstractHttpConfigurer::disable)
            .cors(cors -> cors.configurationSource(request -> {
                CorsConfiguration config = new CorsConfiguration();
                config.setAllowedOrigins(corsOrigins);
                config.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
                config.setAllowedHeaders(List.of("Content-Type", "X-API-KEY", "If-Match", CorrelationIdFilter.HEADER_CORRELATION_ID));
                config.setExposedHeaders(List.of("ETag", RateLimitFilter.HEADER_RATE_LIMIT_REMAINING, CorrelationIdFilter.HEADER_CORRELATION_ID));
                config.setAllowCredentials(false);
                config.setMaxAge(3600L);
                return config;
            }))
            .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .authorizeHttpRequests(auth -> {
                auth.requestMatchers("/actuator/health", "/actuator/health/**").permitAll();
                auth.requestMatchers("/error").permitAll();
                if (openApiEnabled) {
                    auth.requestMatchers("/v3/api-docs", "/v3/api-docs/**", "/swagger-ui.html", "/swagger-ui/**").permitAll();
                }
                auth.anyRequest().authenticated();
            })
            .addFilterBefore(new ApiKeyAuthFilter(apiKey, objectMapper, openApiEnabled), UsernamePasswordAuthenticationFilter.class)
            .addFilterBefore(
                new RateLimitFilter(
                    rateLimitBackend,
                    trustForwardedHeaders,
                    trustedProxyHops,
                    objectMapper,
                    openApiEnabled,
                    rateLimitCapacity,
                    rateLimitRefillPeriod
                ),
                ApiKeyAuthFilter.class
            )
            .addFilterBefore(new CorrelationIdFilter(), RateLimitFilter.class);

        return http.build();
    }
}

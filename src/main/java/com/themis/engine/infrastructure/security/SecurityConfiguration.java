package com.themis.engine.infrastructure.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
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

    @Value("${themis.api-key:}")
    private String apiKey;

    @Value("${themis.api-keys:}")
    private String additionalApiKeys;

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

    @Value("${themis.idempotency.store:memory}")
    private String idempotencyStoreType;

    @Value("${themis.idempotency.ttl:1h}")
    private Duration idempotencyTtl;

    @Value("${themis.idempotency.in-progress-ttl:30s}")
    private Duration idempotencyInProgressTtl;

    @Value("${themis.idempotency.max-entries:10000}")
    private int idempotencyMaxEntries;

    @Value("${themis.openapi.enabled:true}")
    private boolean openApiEnabled;

    @Bean
    public ApiKeyRegistry apiKeyRegistry() {
        return ApiKeyRegistry.fromConfiguration(apiKey, additionalApiKeys);
    }

    @Bean
    public IdempotencyBackend idempotencyBackend(
        ObjectProvider<StringRedisTemplate> redisTemplateProvider,
        ObjectMapper objectMapper
    ) {
        InMemoryIdempotencyBackend localFallback = new InMemoryIdempotencyBackend(
            idempotencyMaxEntries,
            idempotencyTtl,
            idempotencyInProgressTtl
        );
        if ("redis".equalsIgnoreCase(idempotencyStoreType)) {
            StringRedisTemplate redisTemplate = redisTemplateProvider.getIfAvailable();
            if (redisTemplate == null) {
                throw new IllegalStateException("themis.idempotency.store=redis requires a configured StringRedisTemplate");
            }
            return new RedisIdempotencyBackend(
                redisTemplate,
                objectMapper,
                localFallback,
                idempotencyTtl,
                idempotencyInProgressTtl
            );
        }
        if (!"memory".equalsIgnoreCase(idempotencyStoreType)) {
            throw new IllegalStateException("Unsupported themis.idempotency.store value: " + idempotencyStoreType);
        }
        return localFallback;
    }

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
        ApiKeyRegistry apiKeyRegistry,
        RateLimitBackend rateLimitBackend,
        IdempotencyBackend idempotencyBackend,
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
                config.setAllowedHeaders(List.of(
                    "Content-Type",
                    "X-API-KEY",
                    "If-Match",
                    CorrelationIdFilter.HEADER_CORRELATION_ID,
                    IdempotencyFilter.HEADER_IDEMPOTENCY_KEY
                ));
                config.setExposedHeaders(List.of(
                    "ETag",
                    RateLimitFilter.HEADER_RATE_LIMIT_REMAINING,
                    CorrelationIdFilter.HEADER_CORRELATION_ID,
                    IdempotencyFilter.HEADER_IDEMPOTENT_REPLAYED,
                    "Deprecation"
                ));
                config.setAllowCredentials(false);
                config.setMaxAge(3600L);
                return config;
            }))
            .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .exceptionHandling(ex -> ex.accessDeniedHandler((request, response, accessDeniedException) -> {
                response.setStatus(HttpStatus.FORBIDDEN.value());
                response.setContentType(MediaType.APPLICATION_JSON_VALUE);
                objectMapper.writeValue(
                    response.getWriter(),
                    SecurityErrorBody.of(
                        HttpStatus.FORBIDDEN.value(),
                        "Forbidden",
                        "The provided API key lacks the required scope for this endpoint."
                    )
                );
            }))
            .authorizeHttpRequests(auth -> {
                auth.requestMatchers("/actuator/health", "/actuator/health/**").permitAll();
                auth.requestMatchers("/error").permitAll();
                if (openApiEnabled) {
                    auth.requestMatchers("/v3/api-docs", "/v3/api-docs/**", "/swagger-ui.html", "/swagger-ui/**").permitAll();
                } else {
                    auth.requestMatchers("/v3/api-docs", "/v3/api-docs/**", "/swagger-ui.html", "/swagger-ui/**")
                        .hasAnyAuthority(ApiKeyScope.READ.authority(), ApiKeyScope.METRICS.authority());
                }
                auth.requestMatchers("/actuator/prometheus").hasAuthority(ApiKeyScope.METRICS.authority());
                auth.requestMatchers(HttpMethod.GET, "/api/**").hasAuthority(ApiKeyScope.READ.authority());
                auth.requestMatchers(HttpMethod.HEAD, "/api/**").hasAuthority(ApiKeyScope.READ.authority());
                auth.requestMatchers("/api/**").hasAuthority(ApiKeyScope.WRITE.authority());
                auth.anyRequest().authenticated();
            })
            .addFilterBefore(new ApiKeyAuthFilter(apiKeyRegistry, objectMapper, openApiEnabled), UsernamePasswordAuthenticationFilter.class)
            .addFilterAfter(new IdempotencyFilter(idempotencyBackend, objectMapper), ApiKeyAuthFilter.class)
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

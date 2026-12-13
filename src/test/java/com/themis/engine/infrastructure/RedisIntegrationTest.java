package com.themis.engine.infrastructure;

import com.themis.engine.IntegrationTest;
import com.themis.engine.application.character.CharacterCommandService;
import com.themis.engine.application.character.CharacterQueryService;
import com.themis.engine.domain.Armor;
import com.themis.engine.domain.Character;
import com.themis.engine.domain.CharacterStore;
import com.themis.engine.domain.CombatantType;
import com.themis.engine.domain.Encounter;
import com.themis.engine.domain.EncounterParticipant;
import com.themis.engine.domain.EncounterStore;
import com.themis.engine.domain.Modifier;
import com.themis.engine.domain.ModifierSource;
import com.themis.engine.domain.ModifierType;
import com.themis.engine.domain.SourceType;
import com.themis.engine.domain.StatType;
import com.themis.engine.infrastructure.security.IdempotencyFilter;
import com.themis.engine.infrastructure.security.RateLimitBackend;
import com.themis.engine.infrastructure.security.RateLimitFilter;
import com.themis.engine.infrastructure.security.RedisIdempotencyBackend;
import com.themis.engine.infrastructure.security.RedisRateLimitBackend;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.cache.transaction.TransactionAwareCacheDecorator;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.data.redis.cache.RedisCache;
import org.springframework.data.redis.cache.RedisCacheManager;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Real Redis + PostgreSQL integration suite executed when {@code SPRING_CACHE_TYPE=redis}
 * (enabled in CI against live PostgreSQL 15 and Redis 7 service containers).
 */
@IntegrationTest
@IntegrationTest.ResetDatabase
@EnabledIfEnvironmentVariable(named = "SPRING_CACHE_TYPE", matches = "redis")
class RedisIntegrationTest {

    @Autowired
    private CacheManager cacheManager;

    @Autowired
    private CharacterStore characterStore;

    @Autowired
    private EncounterStore encounterStore;

    @Autowired
    private CharacterCommandService characterCommandService;

    @Autowired
    private CharacterQueryService characterQueryService;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private StringRedisTemplate redisTemplate;

    @Autowired
    private RateLimitBackend rateLimitBackend;

    @Autowired
    private MockMvc mockMvc;

    @BeforeEach
    void clearRedisKeys() {
        for (String pattern : List.of("themis:ratelimit:*", RedisIdempotencyBackend.KEY_PREFIX + "*")) {
            Set<String> keys = redisTemplate.keys(pattern);
            if (keys != null && !keys.isEmpty()) {
                redisTemplate.delete(keys);
            }
        }
    }

    @Test
    void redisCacheRoundTripsAggregatesAndEvictsImmediatelyOnOptimisticLockRollback() {
        assertInstanceOf(RedisCacheManager.class, cacheManager);
        Cache wrappedCache = cacheManager.getCache("characters");
        assertInstanceOf(TransactionAwareCacheDecorator.class, wrappedCache);
        Cache rawRedisCache = ((TransactionAwareCacheDecorator) wrappedCache).getTargetCache();
        assertInstanceOf(RedisCache.class, rawRedisCache);

        Character hero = new Character(
            "redis-it-hero", "Valeros", 3,
            16, 14, 14, 10, 10, 10,
            24, 3, 3, 1, 1
        );
        hero.equipArmor(new Armor(
            "chain-shirt", "Chain Shirt",
            Map.of(StatType.ARMOR_CLASS, List.of(new Modifier(4, ModifierType.ARMOR, new ModifierSource("chain-shirt", "Chain Shirt", SourceType.ITEM)))),
            4
        ));

        Character savedV0 = characterCommandService.createCharacter(hero);
        assertEquals(0L, savedV0.getVersion());

        // Populate Redis cache and verify round-trip serialization over wire
        Character cached = characterQueryService.getCharacter("redis-it-hero").orElseThrow();
        assertEquals(16, cached.getArmorClass());
        assertNotNull(rawRedisCache.get("redis-it-hero"));

        // Advance DB version to v1 via command service (refreshes Redis to v1)
        Character savedV1 = characterCommandService.damageCharacter("redis-it-hero", 5).orElseThrow();
        assertEquals(1L, savedV1.getVersion());

        // Seed stale v0 snapshot back into Redis, then attempt a stale write inside a rolling-back transaction
        rawRedisCache.put("redis-it-hero", savedV0);
        assertEquals(0L, rawRedisCache.get("redis-it-hero", Character.class).getVersion());

        TransactionTemplate txTemplate = new TransactionTemplate(transactionManager);
        assertThrows(OptimisticLockingFailureException.class, () ->
            txTemplate.executeWithoutResult(status -> characterStore.save(savedV0))
        );

        // Even though the transaction rolled back, the stale entry MUST be evicted from real Redis immediately
        assertNull(rawRedisCache.get("redis-it-hero"));

        // Subsequent query reloads authoritative v1 state from PostgreSQL and repopulates Redis
        Character reloaded = characterQueryService.getCharacter("redis-it-hero").orElseThrow();
        assertEquals(1L, reloaded.getVersion());
        assertEquals(5, reloaded.getCurrentDamage());

        // Encounter serializer round-trip over real Redis
        Encounter enc = new Encounter("redis-it-enc", "Goblin Ambush");
        enc.addParticipant(new EncounterParticipant("redis-it-hero", CombatantType.CHARACTER, "Valeros", null, null, 2));
        encounterStore.save(enc);
        Cache rawEncCache = ((TransactionAwareCacheDecorator) cacheManager.getCache("encounters")).getTargetCache();
        assertNotNull(rawEncCache.get("redis-it-enc"));
    }

    @Test
    void redisRateLimitBackendAndActuatorHealthWorkAgainstLiveRedis() throws Exception {
        assertInstanceOf(RedisRateLimitBackend.class, rateLimitBackend);

        mockMvc.perform(get("/actuator/health"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("UP"));

        String clientIp = "198.51.100.201";
        for (int i = 0; i < 100; i++) {
            mockMvc.perform(get("/api/characters/missing-id")
                    .header("X-API-KEY", "default-dev-key")
                    .header("X-Forwarded-For", clientIp))
                .andExpect(status().isNotFound())
                .andExpect(header().string(RateLimitFilter.HEADER_RATE_LIMIT_REMAINING, String.valueOf(99 - i)));
        }

        assertEquals(Boolean.TRUE, redisTemplate.hasKey("themis:ratelimit:" + clientIp));

        mockMvc.perform(get("/api/characters/missing-id")
                .header("X-API-KEY", "default-dev-key")
                .header("X-Forwarded-For", clientIp))
            .andExpect(status().isTooManyRequests())
            .andExpect(header().string(RateLimitFilter.HEADER_RATE_LIMIT_REMAINING, "0"))
            .andExpect(header().exists(HttpHeaders.RETRY_AFTER));
    }

    @Test
    void redisIdempotencyBackendDeduplicatesMutationsAcrossLiveRedis() throws Exception {
        mockMvc.perform(post("/api/v1/encounters")
                .header("X-API-KEY", "default-dev-key")
                .header(IdempotencyFilter.HEADER_IDEMPOTENCY_KEY, "redis-idem-enc-1")
                .contentType("application/json")
                .content("{\"name\":\"Redis Idempotent Encounter\"}"))
            .andExpect(status().isCreated())
            .andExpect(header().doesNotExist(IdempotencyFilter.HEADER_IDEMPOTENT_REPLAYED));

        mockMvc.perform(post("/api/v1/encounters")
                .header("X-API-KEY", "default-dev-key")
                .header(IdempotencyFilter.HEADER_IDEMPOTENCY_KEY, "redis-idem-enc-1")
                .contentType("application/json")
                .content("{\"name\":\"Redis Idempotent Encounter\"}"))
            .andExpect(status().isCreated())
            .andExpect(header().string(IdempotencyFilter.HEADER_IDEMPOTENT_REPLAYED, "true"));
    }
}

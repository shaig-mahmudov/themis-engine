package com.themis.engine.infrastructure;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.themis.engine.domain.Character;
import com.themis.engine.domain.Encounter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.CachePut;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;

import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ResilientCacheErrorHandlerTest {

    @Test
    void swallowsAllCacheOperationsAndRecordsMetrics() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        ResilientCacheErrorHandler handler = new ResilientCacheErrorHandler(registry);
        Cache cache = mock(Cache.class);
        when(cache.getName()).thenReturn("characters");
        RuntimeException failure = new DataAccessResourceFailureException("Redis connection refused");

        assertThatNoException().isThrownBy(() -> {
            handler.handleCacheGetError(failure, cache, "char-1");
            handler.handleCachePutError(failure, cache, "char-1", "value");
            handler.handleCacheEvictError(failure, cache, "char-1");
            handler.handleCacheClearError(failure, null);
        });

        assertThat(registry.counter(ResilientCacheErrorHandler.METRIC_CACHE_ERROR, "cache", "characters", "operation", "get").count())
            .isEqualTo(1.0);
        assertThat(registry.counter(ResilientCacheErrorHandler.METRIC_CACHE_ERROR, "cache", "characters", "operation", "put").count())
            .isEqualTo(1.0);
        assertThat(registry.counter(ResilientCacheErrorHandler.METRIC_CACHE_ERROR, "cache", "characters", "operation", "evict").count())
            .isEqualTo(1.0);
        assertThat(registry.counter(ResilientCacheErrorHandler.METRIC_CACHE_ERROR, "cache", "unknown", "operation", "clear").count())
            .isEqualTo(1.0);
    }

    @Test
    void springCachingProxyFallsThroughToUnderlyingBeanWhenCacheThrows() {
        try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext(TestCachingConfig.class)) {
            SampleCachedService service = context.getBean(SampleCachedService.class);
            SimpleMeterRegistry registry = context.getBean(SimpleMeterRegistry.class);

            assertThat(service.find("hero-1")).isEqualTo("db-hero-1-1");
            assertThat(service.find("hero-1")).isEqualTo("db-hero-1-2");
            assertThat(service.save("hero-1", "updated")).isEqualTo("updated");
            assertThatNoException().isThrownBy(() -> service.delete("hero-1"));

            assertThat(registry.counter(ResilientCacheErrorHandler.METRIC_CACHE_ERROR, "cache", "characters", "operation", "get").count())
                .isEqualTo(2.0);
            assertThat(registry.counter(ResilientCacheErrorHandler.METRIC_CACHE_ERROR, "cache", "characters", "operation", "put").count())
                .isEqualTo(3.0);
            assertThat(registry.counter(ResilientCacheErrorHandler.METRIC_CACHE_ERROR, "cache", "characters", "operation", "evict").count())
                .isEqualTo(1.0);
        }
    }

    @Test
    void characterAdapterPropagatesOptimisticLockEvenWhenRollbackEvictionFails() {
        CharacterJpaRepository jpaRepository = mock(CharacterJpaRepository.class);
        when(jpaRepository.saveAndFlush(any(CharacterEntity.class)))
            .thenThrow(new ObjectOptimisticLockingFailureException(CharacterEntity.class, "char-1"));

        Cache failingCache = mock(Cache.class);
        doThrow(new DataAccessResourceFailureException("Redis down"))
            .when(failingCache).evictIfPresent("char-1");
        CacheManager cacheManager = mock(CacheManager.class);
        when(cacheManager.getCache("characters")).thenReturn(failingCache);

        PostgresCharacterRepositoryAdapter adapter =
            new PostgresCharacterRepositoryAdapter(jpaRepository, new ObjectMapper(), cacheManager);
        Character hero = new Character("char-1", "Valeros", 1, 14, 12, 12, 10, 10, 10, 10, 1, 2, 0, 0);

        assertThatThrownBy(() -> adapter.save(hero))
            .isInstanceOf(ObjectOptimisticLockingFailureException.class);
    }

    @Test
    void encounterAdapterPropagatesOptimisticLockEvenWhenRollbackEvictionFails() {
        EncounterJpaRepository jpaRepository = mock(EncounterJpaRepository.class);
        when(jpaRepository.saveAndFlush(any(EncounterEntity.class)))
            .thenThrow(new ObjectOptimisticLockingFailureException(EncounterEntity.class, "enc-1"));

        Cache failingCache = mock(Cache.class);
        doThrow(new DataAccessResourceFailureException("Redis down"))
            .when(failingCache).evictIfPresent("enc-1");
        CacheManager cacheManager = mock(CacheManager.class);
        when(cacheManager.getCache("encounters")).thenReturn(failingCache);

        PostgresEncounterRepositoryAdapter adapter =
            new PostgresEncounterRepositoryAdapter(jpaRepository, cacheManager);
        Encounter encounter = new Encounter("enc-1", "Ambush");

        assertThatThrownBy(() -> adapter.save(encounter))
            .isInstanceOf(ObjectOptimisticLockingFailureException.class);
    }

    @Configuration
    @EnableCaching
    static class TestCachingConfig {

        @Bean
        SimpleMeterRegistry meterRegistry() {
            return new SimpleMeterRegistry();
        }

        @Bean
        CacheResilienceConfiguration cacheResilienceConfiguration(org.springframework.beans.factory.ObjectProvider<MeterRegistry> provider) {
            return new CacheResilienceConfiguration(provider);
        }

        @Bean
        CacheManager cacheManager() {
            Cache failingCache = mock(Cache.class);
            when(failingCache.getName()).thenReturn("characters");
            when(failingCache.get(any())).thenThrow(new DataAccessResourceFailureException("Redis get failed"));
            doThrow(new DataAccessResourceFailureException("Redis put failed")).when(failingCache).put(any(), any());
            doThrow(new DataAccessResourceFailureException("Redis evict failed")).when(failingCache).evict(any());
            doThrow(new DataAccessResourceFailureException("Redis evictIfPresent failed")).when(failingCache).evictIfPresent(any());

            CacheManager manager = mock(CacheManager.class);
            when(manager.getCache("characters")).thenReturn(failingCache);
            return manager;
        }

        @Bean
        SampleCachedService sampleCachedService() {
            return new SampleCachedService();
        }
    }

    static class SampleCachedService {
        private final AtomicInteger calls = new AtomicInteger();

        @Cacheable(value = "characters", key = "#id")
        public String find(String id) {
            return "db-" + id + "-" + calls.incrementAndGet();
        }

        @CachePut(value = "characters", key = "#id")
        public String save(String id, String value) {
            return value;
        }

        @CacheEvict(value = "characters", key = "#id")
        public void delete(String id) {
            // no-op
        }
    }
}

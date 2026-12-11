package com.themis.engine.infrastructure;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cache.Cache;
import org.springframework.cache.interceptor.CacheErrorHandler;

/**
 * Resilient {@link CacheErrorHandler} that logs cache failures and records metrics
 * without propagating cache exceptions, allowing PostgreSQL to remain authoritative.
 */
public class ResilientCacheErrorHandler implements CacheErrorHandler {

    public static final String METRIC_CACHE_ERROR = "themis.cache.error.count";

    private static final Logger log = LoggerFactory.getLogger(ResilientCacheErrorHandler.class);

    private final MeterRegistry meterRegistry;

    public ResilientCacheErrorHandler(MeterRegistry meterRegistry) {
        this.meterRegistry = meterRegistry != null ? meterRegistry : new SimpleMeterRegistry();
    }

    @Override
    public void handleCacheGetError(RuntimeException exception, Cache cache, Object key) {
        recordAndLog("get", cache, key, exception);
    }

    @Override
    public void handleCachePutError(RuntimeException exception, Cache cache, Object key, Object value) {
        recordAndLog("put", cache, key, exception);
    }

    @Override
    public void handleCacheEvictError(RuntimeException exception, Cache cache, Object key) {
        recordAndLog("evict", cache, key, exception);
    }

    @Override
    public void handleCacheClearError(RuntimeException exception, Cache cache) {
        recordAndLog("clear", cache, null, exception);
    }

    private void recordAndLog(String operation, Cache cache, Object key, RuntimeException exception) {
        String cacheName = cache != null ? cache.getName() : "unknown";
        meterRegistry.counter(METRIC_CACHE_ERROR, "cache", cacheName, "operation", operation).increment();
        if (key != null) {
            log.warn(
                "Cache {} error on cache '{}' for key '{}'; falling back to authoritative store: {}",
                operation, cacheName, key, exception.getMessage()
            );
        } else {
            log.warn(
                "Cache {} error on cache '{}'; falling back to authoritative store: {}",
                operation, cacheName, exception.getMessage()
            );
        }
    }
}

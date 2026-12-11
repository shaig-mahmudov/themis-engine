package com.themis.engine.infrastructure;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.cache.annotation.CachingConfigurer;
import org.springframework.cache.interceptor.CacheErrorHandler;
import org.springframework.context.annotation.Configuration;

/**
 * Registers {@link ResilientCacheErrorHandler} for Spring Cache annotations
 * without overriding the auto-configured or Redis {@code CacheManager}.
 */
@Configuration
public class CacheResilienceConfiguration implements CachingConfigurer {

    private final ResilientCacheErrorHandler cacheErrorHandler;

    public CacheResilienceConfiguration(ObjectProvider<MeterRegistry> meterRegistryProvider) {
        MeterRegistry registry = meterRegistryProvider.getIfAvailable(SimpleMeterRegistry::new);
        this.cacheErrorHandler = new ResilientCacheErrorHandler(registry);
    }

    @Override
    public CacheErrorHandler errorHandler() {
        return cacheErrorHandler;
    }
}

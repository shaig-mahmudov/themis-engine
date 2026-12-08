package com.themis.engine;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.junit.jupiter.SpringExtension;

/**
 * JUnit 5 extension that resets the database via Flyway clean/migrate and clears
 * Spring caches before each test method to guarantee isolation across shared containers.
 */
public class FlywayDatabaseResetExtension implements BeforeEachCallback {

    @Override
    public void beforeEach(ExtensionContext context) {
        ApplicationContext applicationContext = SpringExtension.getApplicationContext(context);

        Flyway flyway = applicationContext.getBeanProvider(Flyway.class).getIfAvailable();
        if (flyway != null) {
            flyway.clean();
            flyway.migrate();
        }

        CacheManager cacheManager = applicationContext.getBeanProvider(CacheManager.class).getIfAvailable();
        if (cacheManager != null) {
            for (String cacheName : cacheManager.getCacheNames()) {
                Cache cache = cacheManager.getCache(cacheName);
                if (cache != null) {
                    cache.clear();
                }
            }
        }
    }
}

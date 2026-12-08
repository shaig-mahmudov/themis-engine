package com.themis.engine.infrastructure;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.themis.engine.domain.Character;
import com.themis.engine.domain.Encounter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.cache.concurrent.ConcurrentMapCache;
import org.springframework.cache.transaction.TransactionAwareCacheDecorator;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * Verifies that optimistic-lock cache evictions execute immediately against the
 * underlying cache even when the cache is wrapped in {@link TransactionAwareCacheDecorator}
 * inside an active transaction that rolls back.
 */
class TransactionAwareCacheEvictionTest {

    @AfterEach
    void clearTransactionSynchronization() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void characterAdapterEvictsUnderlyingTargetCacheImmediatelyDuringRollback() {
        CharacterJpaRepository jpaRepository = mock(CharacterJpaRepository.class);
        when(jpaRepository.saveAndFlush(any(CharacterEntity.class)))
            .thenThrow(new ObjectOptimisticLockingFailureException(CharacterEntity.class, "char-tx-1"));

        Cache targetCache = new ConcurrentMapCache("characters");
        Character cachedStale = new Character(
            "char-tx-1", "Valeros", 1,
            14, 12, 12, 10, 10, 10,
            10, 1, 2, 0, 0
        );
        cachedStale.restoreVersion(0L);
        targetCache.put("char-tx-1", cachedStale);

        TransactionAwareCacheDecorator txAwareCache = new TransactionAwareCacheDecorator(targetCache);
        CacheManager cacheManager = mock(CacheManager.class);
        when(cacheManager.getCache("characters")).thenReturn(txAwareCache);

        PostgresCharacterRepositoryAdapter adapter =
            new PostgresCharacterRepositoryAdapter(jpaRepository, new ObjectMapper(), cacheManager);

        // Simulate an active Spring transaction that will roll back (afterCommit never fires)
        TransactionSynchronizationManager.initSynchronization();

        assertThrows(ObjectOptimisticLockingFailureException.class, () -> adapter.save(cachedStale));

        // Even before commit (and if rolled back), the underlying target cache MUST already be evicted
        assertNull(targetCache.get("char-tx-1"));
        assertTrue(TransactionSynchronizationManager.getSynchronizations().isEmpty());
    }

    @Test
    void encounterAdapterEvictsUnderlyingTargetCacheImmediatelyDuringRollback() {
        EncounterJpaRepository jpaRepository = mock(EncounterJpaRepository.class);
        when(jpaRepository.saveAndFlush(any(EncounterEntity.class)))
            .thenThrow(new ObjectOptimisticLockingFailureException(EncounterEntity.class, "enc-tx-1"));

        Cache targetCache = new ConcurrentMapCache("encounters");
        Encounter cachedStale = new Encounter("enc-tx-1", "Ambush");
        cachedStale.restoreVersion(0L);
        targetCache.put("enc-tx-1", cachedStale);

        TransactionAwareCacheDecorator txAwareCache = new TransactionAwareCacheDecorator(targetCache);
        CacheManager cacheManager = mock(CacheManager.class);
        when(cacheManager.getCache("encounters")).thenReturn(txAwareCache);

        PostgresEncounterRepositoryAdapter adapter =
            new PostgresEncounterRepositoryAdapter(jpaRepository, cacheManager);

        TransactionSynchronizationManager.initSynchronization();

        assertThrows(ObjectOptimisticLockingFailureException.class, () -> adapter.save(cachedStale));

        assertNull(targetCache.get("enc-tx-1"));
        assertTrue(TransactionSynchronizationManager.getSynchronizations().isEmpty());
    }
}

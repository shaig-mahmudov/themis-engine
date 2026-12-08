package com.themis.engine.infrastructure;

import com.themis.engine.IntegrationTest;
import com.themis.engine.application.character.CharacterCommandService;
import com.themis.engine.application.character.CharacterQueryService;
import com.themis.engine.domain.Character;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/**
 * End-to-end integration test verifying that concurrent character mutations
 * through {@link CharacterCommandService} retry cleanly on optimistic-lock conflicts
 * without losing updates.
 */
@IntegrationTest
@IntegrationTest.ResetDatabase
class OptimisticLockingRetryIntegrationTest {

    @Autowired
    private CharacterCommandService characterCommandService;

    @Autowired
    private CharacterQueryService characterQueryService;

    @Test
    void concurrentDamageCommandsRetryCleanlyWithoutLostUpdates() throws Exception {
        Character hero = new Character(
            "concurrent-hero", "Valeros", 5,
            16, 12, 16, 10, 10, 10,
            50, 5, 4, 2, 1
        );
        Character created = characterCommandService.createCharacter(hero);
        assertEquals(0L, created.getVersion());

        int threads = 2;
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        List<Future<Character>> futures = new ArrayList<>();

        try {
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    assertTrue(start.await(5, TimeUnit.SECONDS));
                    return characterCommandService.damageCharacter("concurrent-hero", 7).orElseThrow();
                }));
            }

            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();

            for (Future<Character> future : futures) {
                assertNotNull(future.get(10, TimeUnit.SECONDS));
            }
        } finally {
            pool.shutdownNow();
        }

        Character reloaded = characterQueryService.getCharacter("concurrent-hero").orElseThrow();
        assertEquals(14, reloaded.getCurrentDamage());
        assertEquals(2L, reloaded.getVersion());
    }
}

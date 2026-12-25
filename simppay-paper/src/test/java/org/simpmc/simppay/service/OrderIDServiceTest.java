package org.simpmc.simppay.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.*;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;

class OrderIDServiceTest {

    private static final Logger TEST_LOGGER = Logger.getLogger("OrderIDServiceTest");

    @Test
    void generatesStrictlyUniqueConcurrentOrderIdsAndPersistsAcrossReinit(@TempDir Path tempDir) throws Exception {
        File folder = tempDir.toFile();
        OrderIDService.init(folder, TEST_LOGGER);

        int threads = 16;
        int perThread = 20;
        int total = threads * perThread;

        ExecutorService pool = Executors.newFixedThreadPool(threads);
        Set<Long> generated = ConcurrentHashMap.newKeySet();
        List<Future<?>> futures = new ArrayList<>();
        for (int t = 0; t < threads; t++) {
            futures.add(pool.submit(() -> {
                for (int i = 0; i < perThread; i++) {
                    generated.add(OrderIDService.getNextId());
                }
            }));
        }
        for (Future<?> f : futures) {
            f.get();
        }
        pool.shutdownNow();

        assertEquals(total, generated.size(), "Every generated orderCode must be strictly unique");
        long persisted = Long.parseLong(Files.readString(tempDir.resolve("last_id.txt"), StandardCharsets.UTF_8).trim());
        assertEquals(total, persisted);

        // Re-init simulates server restart: next ID must continue sequentially without colliding
        OrderIDService.init(folder, TEST_LOGGER);
        assertEquals(total + 1L, OrderIDService.getNextId());
    }

    @Test
    void corruptedLastIdFileFallsBackToEpochSecondsInsteadOfZero(@TempDir Path tempDir) throws Exception {
        Path file = tempDir.resolve("last_id.txt");
        Files.writeString(file, "CORRUPTED_DATA", StandardCharsets.UTF_8);

        long beforeSeconds = System.currentTimeMillis() / 1000L;
        OrderIDService.init(tempDir.toFile(), TEST_LOGGER);
        long nextId = OrderIDService.getNextId();

        assertTrue(nextId > beforeSeconds, "Corrupted last_id.txt must seed >= epoch seconds, got " + nextId);
        long persisted = Long.parseLong(Files.readString(file, StandardCharsets.UTF_8).trim());
        assertEquals(nextId, persisted);
    }
}

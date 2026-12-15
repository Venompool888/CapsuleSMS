package io.github.venompool888.capsulesms.sms;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import io.github.venompool888.capsulesms.testutil.InMemorySharedPreferences;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

public final class TrashStoreTest {
    @Test public void addAllPersistsBatchInSingleCommit() {
        InMemorySharedPreferences prefs = new InMemorySharedPreferences();
        TrashStore store = new TrashStore(prefs);
        List<TrashStore.Entry> batch = new ArrayList<>();
        long now = System.currentTimeMillis();
        for (int i = 0; i < 40; i++) {
            batch.add(new TrashStore.Entry(i, "+1000" + i, "msg-" + i, now + i, 1, 1, 1, -1, now + i));
        }

        store.addAll(batch);

        assertEquals(1, prefs.commitCount());
        assertEquals(40, store.all().size());
    }

    @Test public void separateInstancesSynchronizeConcurrentlyWithoutLosingEntries() throws Exception {
        InMemorySharedPreferences prefs = new InMemorySharedPreferences();
        int threads = 8;
        int perThread = 15;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        List<Callable<Void>> tasks = new ArrayList<>();
        long baseTime = System.currentTimeMillis();
        for (int t = 0; t < threads; t++) {
            final int worker = t;
            tasks.add(() -> {
                for (int i = 0; i < perThread; i++) {
                    // Distinct TrashStore instance per operation — reproduces multi-caller access.
                    TrashStore instance = new TrashStore(prefs);
                    instance.add(new TrashStore.Entry(
                            worker * 100L + i, "+1555" + worker, "body-" + worker + "-" + i,
                            baseTime + i, 1, 1, 1, -1, baseTime + worker * 1000L + i));
                }
                return null;
            });
        }
        try {
            List<Future<Void>> futures = pool.invokeAll(tasks);
            for (Future<Void> f : futures) f.get();
        } finally {
            pool.shutdownNow();
        }

        List<TrashStore.Entry> saved = new TrashStore(prefs).all();
        assertEquals(threads * perThread, saved.size());
    }

    @Test public void enforceLimitsKeepsNewestEntriesByCountAndByteCap() {
        List<TrashStore.Entry> entries = new ArrayList<>();
        for (int i = 1; i <= 10; i++) {
            entries.add(new TrashStore.Entry(
                    i, "+123", "payload-" + i + "-" + "x".repeat(40),
                    i * 1000L, 1, 1, 1, -1, i * 1000L));
        }

        List<TrashStore.Entry> countBounded = TrashStore.enforceLimits(entries, 4, 1_000_000);
        assertEquals(4, countBounded.size());
        assertEquals(10_000L, countBounded.get(0).deletedAt());
        assertEquals(7_000L, countBounded.get(3).deletedAt());

        List<TrashStore.Entry> byteBounded = TrashStore.enforceLimits(entries, 100, 500);
        assertTrue(byteBounded.size() >= 1 && byteBounded.size() < entries.size());
        assertEquals(10_000L, byteBounded.get(0).deletedAt());
    }
}

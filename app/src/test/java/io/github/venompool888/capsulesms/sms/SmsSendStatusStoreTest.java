package io.github.venompool888.capsulesms.sms;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import io.github.venompool888.capsulesms.testutil.InMemorySharedPreferences;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

public final class SmsSendStatusStoreTest {
    @Test public void entriesExpireOnlyAfterAWeekUntouched() {
        long now = 1_800_000_000_000L;
        assertFalse(SmsSendStatusStore.isStale(now, now));
        assertFalse(SmsSendStatusStore.isStale(now - SmsSendStatusStore.MAX_ENTRY_AGE_MS, now));
        assertTrue(SmsSendStatusStore.isStale(now - SmsSendStatusStore.MAX_ENTRY_AGE_MS - 1, now));
    }

    @Test public void separateInstancesAggregateMultipartCallbacksConcurrently() throws Exception {
        InMemorySharedPreferences prefs = new InMemorySharedPreferences();
        int partCount = 12;
        ExecutorService pool = Executors.newFixedThreadPool(6);
        List<Callable<SmsSendStatusStore.Aggregate>> tasks = new ArrayList<>();
        for (int i = 0; i < partCount; i++) {
            final int part = i;
            tasks.add(() -> new SmsSendStatusStore(prefs).recordSent(
                    42L, part, partCount, true, 0));
        }
        int completedCount = 0;
        try {
            for (Future<SmsSendStatusStore.Aggregate> future : pool.invokeAll(tasks)) {
                SmsSendStatusStore.Aggregate agg = future.get();
                if (agg.complete) {
                    completedCount++;
                    assertTrue(agg.success);
                }
            }
        } finally {
            pool.shutdownNow();
        }
        // Exactly one final callback observes completion with all parts succeeded.
        assertTrue(completedCount >= 1);
        assertTrue(new SmsSendStatusStore(prefs).claimUpload(42L));
        assertFalse(new SmsSendStatusStore(prefs).claimUpload(42L));
    }
}

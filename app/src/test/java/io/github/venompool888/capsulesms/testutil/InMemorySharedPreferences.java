package io.github.venompool888.capsulesms.testutil;

import android.content.SharedPreferences;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Thread-safe in-memory {@link SharedPreferences} fake for JVM unit tests.
 * Tracks {@code commit()} vs {@code apply()} counts to verify durability and batching invariants.
 */
public final class InMemorySharedPreferences implements SharedPreferences {
    private final Map<String, Object> data = new ConcurrentHashMap<>();
    private final AtomicInteger commitCount = new AtomicInteger();
    private final AtomicInteger applyCount = new AtomicInteger();

    public int commitCount() { return commitCount.get(); }
    public int applyCount() { return applyCount.get(); }

    @Override public Map<String, ?> getAll() { return new HashMap<>(data); }

    @Override public String getString(String key, String defValue) {
        Object value = data.get(key);
        return value instanceof String ? (String) value : defValue;
    }

    @SuppressWarnings("unchecked")
    @Override public Set<String> getStringSet(String key, Set<String> defValues) {
        Object value = data.get(key);
        return value instanceof Set ? new HashSet<>((Set<String>) value) : defValues;
    }

    @Override public int getInt(String key, int defValue) {
        Object value = data.get(key);
        return value instanceof Integer ? (Integer) value : defValue;
    }

    @Override public long getLong(String key, long defValue) {
        Object value = data.get(key);
        return value instanceof Long ? (Long) value : defValue;
    }

    @Override public float getFloat(String key, float defValue) {
        Object value = data.get(key);
        return value instanceof Float ? (Float) value : defValue;
    }

    @Override public boolean getBoolean(String key, boolean defValue) {
        Object value = data.get(key);
        return value instanceof Boolean ? (Boolean) value : defValue;
    }

    @Override public boolean contains(String key) { return data.containsKey(key); }

    @Override public Editor edit() { return new FakeEditor(); }

    @Override public void registerOnSharedPreferenceChangeListener(
            OnSharedPreferenceChangeListener listener) {}

    @Override public void unregisterOnSharedPreferenceChangeListener(
            OnSharedPreferenceChangeListener listener) {}

    private final class FakeEditor implements Editor {
        private final Map<String, Object> pending = new HashMap<>();
        private final Set<String> removals = new HashSet<>();
        private boolean clearRequested;

        @Override public Editor putString(String key, String value) {
            if (value == null) removals.add(key); else pending.put(key, value);
            return this;
        }

        @Override public Editor putStringSet(String key, Set<String> values) {
            if (values == null) removals.add(key); else pending.put(key, new HashSet<>(values));
            return this;
        }

        @Override public Editor putInt(String key, int value) {
            pending.put(key, value);
            return this;
        }

        @Override public Editor putLong(String key, long value) {
            pending.put(key, value);
            return this;
        }

        @Override public Editor putFloat(String key, float value) {
            pending.put(key, value);
            return this;
        }

        @Override public Editor putBoolean(String key, boolean value) {
            pending.put(key, value);
            return this;
        }

        @Override public Editor remove(String key) {
            removals.add(key);
            pending.remove(key);
            return this;
        }

        @Override public Editor clear() {
            clearRequested = true;
            pending.clear();
            removals.clear();
            return this;
        }

        @Override public boolean commit() {
            flush();
            commitCount.incrementAndGet();
            return true;
        }

        @Override public void apply() {
            flush();
            applyCount.incrementAndGet();
        }

        private void flush() {
            synchronized (data) {
                if (clearRequested) data.clear();
                for (String key : removals) data.remove(key);
                data.putAll(pending);
            }
        }
    }
}

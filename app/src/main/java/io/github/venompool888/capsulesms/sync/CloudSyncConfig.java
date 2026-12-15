package io.github.venompool888.capsulesms.sync;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import android.util.Log;

import io.github.venompool888.capsulesms.R;

import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.security.MessageDigest;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

public final class CloudSyncConfig {
    private static final String PREFS = "cloud_sync_config";
    private static final String TOKEN_KEY_ALIAS = "capsule_cloud_token_v1";
    private static final String KEY_AUTH_REVOKED = "auth_revoked";
    private static final String KEY_PINNED_PEER_KEYS = "pinned_peer_keys";
    private static final Object KEYSTORE_LOCK = new Object();
    private static final Object PIN_LOCK = new Object();

    private final Context context;
    private final SharedPreferences prefs;

    public enum PinStatus {
        MATCHED,
        PINNED_NEW,
        MISMATCH,
        INVALID_KEY
    }

    public CloudSyncConfig(Context context) {
        Context app = context.getApplicationContext();
        this.context = app != null ? app : context;
        this.prefs = this.context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    CloudSyncConfig(SharedPreferences prefs) {
        this.context = null;
        this.prefs = prefs;
    }

    Context context() {
        return context;
    }

    String string(int resId, String fallback, Object... args) {
        if (context != null) {
            return args.length == 0 ? context.getString(resId) : context.getString(resId, args);
        }
        return args.length == 0 ? fallback : String.format(java.util.Locale.ROOT, fallback, args);
    }

    public boolean hasStoredConnection() {
        return !server().isBlank()
                && !deviceId().isBlank()
                && !prefs.getString("token_ciphertext", "").isBlank()
                && !prefs.getString("token_iv", "").isBlank();
    }

    public boolean isAuthRevoked() {
        return prefs.getBoolean(KEY_AUTH_REVOKED, false);
    }

    public boolean isConnected() {
        return !server().isBlank()
                && !deviceId().isBlank()
                && !isAuthRevoked()
                && !token().isBlank();
    }

    public boolean isHealthyConnected() {
        return isConnected() && lastError().isBlank();
    }

    public String server() { return prefs.getString("server", ""); }
    public String deviceId() { return prefs.getString("device_id", ""); }
    public String account() { return prefs.getString("account", ""); }

    /** Errors are kept per channel so a clean upload doesn't hide a pull problem, or the reverse. */
    static final String UPLOAD = "upload";
    static final String PULL = "pull";
    static final String KEYSTORE = "keystore";
    static final String AUTH = "auth";

    /** The most recent error that a later clean run of the same channel hasn't cleared. */
    public String lastError() {
        String current = newestError(
                prefs.getString("last_error_" + UPLOAD, ""), prefs.getLong("last_error_at_" + UPLOAD, 0),
                prefs.getString("last_error_" + PULL, ""), prefs.getLong("last_error_at_" + PULL, 0));
        long currentAt = Math.max(
                prefs.getLong("last_error_at_" + UPLOAD, 0),
                prefs.getLong("last_error_at_" + PULL, 0));
        String keystoreError = prefs.getString("last_error_" + KEYSTORE, "");
        long keystoreAt = prefs.getLong("last_error_at_" + KEYSTORE, 0);
        if (!keystoreError.isBlank()) {
            current = newestError(current, currentAt, keystoreError, keystoreAt);
            currentAt = Math.max(currentAt, keystoreAt);
        }
        String authError = prefs.getString("last_error_" + AUTH, "");
        long authAt = prefs.getLong("last_error_at_" + AUTH, 0);
        if (!authError.isBlank()) {
            current = newestError(current, currentAt, authError, authAt);
        }
        // Until the first clean run removes it, still show an error left by an older build.
        return current.isBlank() ? prefs.getString("last_error", "") : current;
    }

    void recordError(String channel, String message) {
        prefs.edit()
                .putString("last_error_" + channel, message)
                .putLong("last_error_at_" + channel, System.currentTimeMillis())
                .apply();
    }

    void markAuthRevoked(String message) {
        prefs.edit()
                .putBoolean(KEY_AUTH_REVOKED, true)
                .putString("last_error_" + AUTH, message)
                .putLong("last_error_at_" + AUTH, System.currentTimeMillis())
                .commit();
    }

    /** Clears the channel's error unless it was recorded at or after {@code runStartedAt}. */
    void clearErrorIfNoneSince(String channel, long runStartedAt) {
        if (prefs.getLong("last_error_at_" + channel, 0) >= runStartedAt) return;
        SharedPreferences.Editor editor = prefs.edit()
                .remove("last_error_" + channel)
                .remove("last_error_at_" + channel);
        // Written by builds before errors were split per channel, and never cleared. Only a
        // pull proves the server answered; an empty outbox flush succeeds even offline.
        if (PULL.equals(channel)) editor.remove("last_error");
        editor.apply();
    }

    static String newestError(String first, long firstAt, String second, long secondAt) {
        if (first.isBlank()) return second;
        if (second.isBlank()) return first;
        return secondAt > firstAt ? second : first;
    }

    public String token() {
        String encoded = prefs.getString("token_ciphertext", "");
        String iv = prefs.getString("token_iv", "");
        if (encoded.isBlank() || iv.isBlank()) return "";
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, tokenKey(),
                    new GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP)));
            byte[] clear = cipher.doFinal(Base64.decode(encoded, Base64.NO_WRAP));
            return new String(clear, StandardCharsets.UTF_8);
        } catch (Exception error) {
            Log.e("CapsuleCloudSync", "Failed to decrypt stored device token", error);
            recordError(KEYSTORE, string(
                    R.string.cloud_error_token_keystore,
                    "Could not read saved cloud sync token (Keystore error). Please reconnect to the server."));
            return "";
        }
    }

    public void storeConnection(String server, String deviceId, String token, String account) {
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, tokenKey());
            byte[] encrypted = cipher.doFinal(token.getBytes(StandardCharsets.UTF_8));
            boolean committed = prefs.edit()
                    .putString("server", server)
                    .putString("device_id", deviceId)
                    .putString("account", account)
                    .putString("token_iv", Base64.encodeToString(cipher.getIV(), Base64.NO_WRAP))
                    .putString("token_ciphertext", Base64.encodeToString(encrypted, Base64.NO_WRAP))
                    .remove(KEY_AUTH_REVOKED)
                    .remove("last_error_" + KEYSTORE)
                    .remove("last_error_at_" + KEYSTORE)
                    .remove("last_error_" + AUTH)
                    .remove("last_error_at_" + AUTH)
                    .commit();
            if (!committed) {
                throw new IllegalStateException(string(
                        R.string.cloud_error_persist_config,
                        "Could not persist cloud sync connection config"));
            }
        } catch (IllegalStateException error) {
            throw error;
        } catch (Exception error) {
            throw new IllegalStateException(string(
                    R.string.cloud_error_save_token,
                    "Could not securely save device token"), error);
        }
    }

    public void clear() {
        synchronized (PIN_LOCK) {
            prefs.edit().clear().commit();
        }
    }

    public String pinnedPeerKey(String deviceId) {
        if (deviceId == null || deviceId.isBlank()) return null;
        synchronized (PIN_LOCK) {
            JSONObject pins = readPinnedKeys();
            String value = pins.optString(deviceId, "");
            return value.isBlank() ? null : value;
        }
    }

    /**
     * Trust-On-First-Use (TOFU) verification for a peer's public key.
     * Pins the key synchronously on first sight and rejects silent key changes.
     */
    public PinStatus verifyOrPinPeerKey(String deviceId, String publicKey) {
        if (deviceId == null || deviceId.isBlank() || publicKey == null || publicKey.isBlank()) {
            return PinStatus.INVALID_KEY;
        }
        String normalized = publicKey.trim();
        synchronized (PIN_LOCK) {
            JSONObject pins = readPinnedKeys();
            String existing = pins.optString(deviceId, "");
            if (existing.isBlank()) {
                try {
                    pins.put(deviceId, normalized);
                    if (!prefs.edit().putString(KEY_PINNED_PEER_KEYS, pins.toString()).commit()) {
                        throw new IllegalStateException(string(
                                R.string.cloud_error_save_pin,
                                "Could not save peer public key pin"));
                    }
                    return PinStatus.PINNED_NEW;
                } catch (IllegalStateException error) {
                    throw error;
                } catch (Exception error) {
                    throw new IllegalStateException(string(
                            R.string.cloud_error_save_pin,
                            "Could not save peer public key pin"), error);
                }
            }
            boolean equal = MessageDigest.isEqual(
                    existing.getBytes(StandardCharsets.UTF_8),
                    normalized.getBytes(StandardCharsets.UTF_8));
            return equal ? PinStatus.MATCHED : PinStatus.MISMATCH;
        }
    }

    /** Explicitly replaces a peer's pinned public key after manual user verification. */
    public void trustPeerKey(String deviceId, String publicKey) {
        if (deviceId == null || deviceId.isBlank() || publicKey == null || publicKey.isBlank()) {
            return;
        }
        synchronized (PIN_LOCK) {
            JSONObject pins = readPinnedKeys();
            try {
                pins.put(deviceId, publicKey.trim());
                prefs.edit().putString(KEY_PINNED_PEER_KEYS, pins.toString()).commit();
            } catch (Exception ignored) {}
        }
    }

    public static String keyFingerprint(String publicKeyBase64) {
        if (publicKeyBase64 == null || publicKeyBase64.isBlank()) return "—";
        try {
            byte[] keyBytes;
            try {
                keyBytes = java.util.Base64.getDecoder().decode(publicKeyBase64.trim());
            } catch (IllegalArgumentException ignored) {
                keyBytes = publicKeyBase64.trim().getBytes(StandardCharsets.UTF_8);
            }
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(keyBytes);
            StringBuilder out = new StringBuilder(19);
            for (int i = 0; i < 8; i++) {
                if (i > 0 && i % 2 == 0) out.append('-');
                out.append(String.format(java.util.Locale.ROOT, "%02X", digest[i] & 0xFF));
            }
            return out.toString();
        } catch (Exception ignored) {
            return "—";
        }
    }

    private JSONObject readPinnedKeys() {
        String raw = prefs.getString(KEY_PINNED_PEER_KEYS, "{}");
        try {
            return raw == null || raw.isBlank() ? new JSONObject() : new JSONObject(raw);
        } catch (Exception ignored) {
            return new JSONObject();
        }
    }

    private SecretKey tokenKey() throws Exception {
        synchronized (KEYSTORE_LOCK) {
            KeyStore keyStore = KeyStore.getInstance("AndroidKeyStore");
            keyStore.load(null);
            if (keyStore.containsAlias(TOKEN_KEY_ALIAS)) {
                return (SecretKey) keyStore.getKey(TOKEN_KEY_ALIAS, null);
            }
            KeyGenerator generator = KeyGenerator.getInstance(
                    KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
            generator.init(new KeyGenParameterSpec.Builder(
                    TOKEN_KEY_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build());
            return generator.generateKey();
        }
    }
}

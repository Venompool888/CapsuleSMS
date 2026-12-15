package io.github.venompool888.capsulesms.sync;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import io.github.venompool888.capsulesms.R;

import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.security.InvalidAlgorithmParameterException;
import java.security.InvalidKeyException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.InvalidKeySpecException;
import java.security.spec.X509EncodedKeySpec;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import javax.crypto.BadPaddingException;
import javax.crypto.Cipher;
import javax.crypto.IllegalBlockSizeException;
import javax.crypto.KeyAgreement;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

final class CloudCrypto {
    private static final String KEY_ALIAS = "capsule_cloud_ecdh_v1";
    private static final SecureRandom RANDOM = new SecureRandom();

    static String publicKeyBase64() throws Exception {
        return Base64.encodeToString(keyPair().getPublic().getEncoded(), Base64.NO_WRAP);
    }

    static boolean isUsablePublicKey(String base64) {
        if (base64 == null || base64.isBlank()) return false;
        try {
            decodePublicKey(base64);
            return true;
        } catch (Exception ignored) {
            return false;
        }
    }

    static JSONObject encrypt(
            Context context, String eventId, JSONObject payload,
            List<CloudSyncEngine.Device> targets) throws Exception {
        KeyGenerator generator = KeyGenerator.getInstance("AES");
        generator.init(256);
        SecretKey contentKey = generator.generateKey();
        byte[] payloadIv = randomIv();
        byte[] payloadCiphertext = aesGcm(
                Cipher.ENCRYPT_MODE, contentKey, payloadIv,
                eventId.getBytes(StandardCharsets.UTF_8),
                payload.toString().getBytes(StandardCharsets.UTF_8));

        JSONObject wrappedKeys = new JSONObject();
        PrivateKey ownPrivate = keyPair().getPrivate();
        for (CloudSyncEngine.Device target : targets) {
            if (target.publicKey == null || target.publicKey.isBlank()) {
                throw new IllegalStateException(str(
                        context, R.string.cloud_error_crypto_missing_key,
                        "Device \"%1$s\" has no encryption public key; please reconnect it",
                        target.name));
            }
            byte[] shared = agree(context, ownPrivate, decodePublicKey(target.publicKey));
            SecretKey wrappingKey;
            try {
                wrappingKey = wrappingKey(shared, eventId, target.id);
            } finally {
                Arrays.fill(shared, (byte) 0);
            }
            byte[] wrapIv = randomIv();
            byte[] wrapped = aesGcm(
                    Cipher.ENCRYPT_MODE, wrappingKey, wrapIv,
                    (eventId + "\n" + target.id).getBytes(StandardCharsets.UTF_8),
                    contentKey.getEncoded());
            wrappedKeys.put(target.id, new JSONObject()
                    .put("iv", encode(wrapIv))
                    .put("ciphertext", encode(wrapped)));
        }
        if (wrappedKeys.length() != targets.size()) {
            throw new IllegalStateException(str(
                    context, R.string.cloud_error_crypto_wrap_failed,
                    "Could not wrap encryption envelope for all target devices"));
        }
        return new JSONObject()
                .put("version", 1)
                .put("algorithm", "ECDH-P256+A256GCM")
                .put("senderPublicKey", publicKeyBase64())
                .put("payloadIv", encode(payloadIv))
                .put("ciphertext", encode(payloadCiphertext))
                .put("wrappedKeys", wrappedKeys);
    }

    /**
     * Key material for one batch of decryptions, such as one pull. Loading the Keystore key and
     * running ECDH in it cost tens of milliseconds per message; within a session both happen once
     * per sending device. The shared secrets are wiped on close and never outlive the session.
     */
    static final class Session implements AutoCloseable {
        private PrivateKey ownPrivate;
        private final Map<String, byte[]> sharedBySenderKey = new HashMap<>();

        byte[] sharedSecret(Context context, String senderKey) throws Exception {
            byte[] cached = sharedBySenderKey.get(senderKey);
            if (cached != null) return cached;
            if (ownPrivate == null) ownPrivate = keyPair().getPrivate();
            byte[] shared = agree(context, ownPrivate, decodePublicKey(senderKey));
            sharedBySenderKey.put(senderKey, shared);
            return shared;
        }

        @Override
        public void close() {
            for (byte[] shared : sharedBySenderKey.values()) Arrays.fill(shared, (byte) 0);
            sharedBySenderKey.clear();
            ownPrivate = null;
        }
    }

    static JSONObject decrypt(
            Context context, Session session, String eventId, String currentDeviceId,
            String registeredSourceKey, JSONObject envelope) throws Exception {
        if (envelope.optInt("version") != 1
                || !"ECDH-P256+A256GCM".equals(envelope.optString("algorithm"))) {
            throw new InvalidEnvelopeException(str(
                    context, R.string.cloud_error_crypto_unsupported_envelope,
                    "Unsupported encryption envelope"));
        }
        String senderKey = envelope.getString("senderPublicKey");
        if (!constantTimeEquals(senderKey, registeredSourceKey)) {
            throw new InvalidEnvelopeException(str(
                    context, R.string.cloud_error_crypto_key_mismatch,
                    "Sender public key does not match server record"));
        }
        JSONObject wrapped = envelope.getJSONObject("wrappedKeys").getJSONObject(currentDeviceId);
        try {
            SecretKey wrappingKey = wrappingKey(
                    session.sharedSecret(context, senderKey), eventId, currentDeviceId);
            byte[] contentKeyBytes = aesGcm(
                    Cipher.DECRYPT_MODE, wrappingKey, decode(wrapped.getString("iv")),
                    (eventId + "\n" + currentDeviceId).getBytes(StandardCharsets.UTF_8),
                    decode(wrapped.getString("ciphertext")));
            if (contentKeyBytes.length != 32) {
                throw new InvalidEnvelopeException(str(
                        context, R.string.cloud_error_crypto_invalid_cek,
                        "Invalid content key length"));
            }
            SecretKey contentKey = new SecretKeySpec(contentKeyBytes, "AES");
            byte[] plaintext = aesGcm(
                    Cipher.DECRYPT_MODE, contentKey, decode(envelope.getString("payloadIv")),
                    eventId.getBytes(StandardCharsets.UTF_8),
                    decode(envelope.getString("ciphertext")));
            return new JSONObject(new String(plaintext, StandardCharsets.UTF_8));
        } catch (InvalidKeySpecException | InvalidAlgorithmParameterException
                 | BadPaddingException | IllegalBlockSizeException | IllegalArgumentException error) {
            throw new InvalidEnvelopeException(str(
                    context, R.string.cloud_error_crypto_decrypt_failed,
                    "Could not decrypt encryption envelope"), error);
        }
    }

    static final class InvalidEnvelopeException extends Exception {
        InvalidEnvelopeException(String message) {
            super(message);
        }

        InvalidEnvelopeException(String message, Exception cause) {
            super(message, cause);
        }
    }

    private static byte[] agree(
            Context context, PrivateKey ownPrivate, PublicKey otherPublic) throws Exception {
        KeyAgreement agreement = KeyAgreement.getInstance("ECDH");
        agreement.init(ownPrivate);
        try {
            agreement.doPhase(otherPublic, true);
        } catch (InvalidKeyException error) {
            throw new InvalidKeySpecException(str(
                    context, R.string.cloud_error_crypto_key_agreement,
                    "Device public key cannot be used for key agreement"), error);
        }
        return agreement.generateSecret();
    }

    private static String str(Context context, int resId, String fallback, Object... args) {
        if (context != null) {
            return args.length == 0 ? context.getString(resId) : context.getString(resId, args);
        }
        return args.length == 0 ? fallback : String.format(java.util.Locale.ROOT, fallback, args);
    }

    /** Per-event wrapping key; the protocol's derivation, unchanged. */
    static SecretKey wrappingKey(byte[] shared, String eventId, String targetId) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        digest.update("capsule-wrap-v1\n".getBytes(StandardCharsets.UTF_8));
        digest.update(shared);
        digest.update(("\n" + eventId + "\n" + targetId).getBytes(StandardCharsets.UTF_8));
        return new SecretKeySpec(digest.digest(), "AES");
    }

    private static KeyPair keyPair() throws Exception {
        KeyStore keyStore = KeyStore.getInstance("AndroidKeyStore");
        keyStore.load(null);
        if (keyStore.containsAlias(KEY_ALIAS)) {
            PublicKey publicKey = keyStore.getCertificate(KEY_ALIAS).getPublicKey();
            PrivateKey privateKey = (PrivateKey) keyStore.getKey(KEY_ALIAS, null);
            return new KeyPair(publicKey, privateKey);
        }
        KeyPairGenerator generator = KeyPairGenerator.getInstance(
                KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore");
        generator.initialize(new KeyGenParameterSpec.Builder(
                KEY_ALIAS, KeyProperties.PURPOSE_AGREE_KEY)
                .setAlgorithmParameterSpec(new ECGenParameterSpec("secp256r1"))
                .build());
        return generator.generateKeyPair();
    }

    private static PublicKey decodePublicKey(String encoded) throws Exception {
        return KeyFactory.getInstance("EC").generatePublic(
                new X509EncodedKeySpec(Base64.decode(encoded, Base64.NO_WRAP)));
    }

    private static byte[] aesGcm(
            int mode, SecretKey key, byte[] iv, byte[] aad, byte[] input) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(mode, key, new GCMParameterSpec(128, iv));
        cipher.updateAAD(aad);
        return cipher.doFinal(input);
    }

    private static byte[] randomIv() {
        byte[] value = new byte[12];
        RANDOM.nextBytes(value);
        return value;
    }

    private static String encode(byte[] value) {
        return Base64.encodeToString(value, Base64.NO_WRAP);
    }

    private static byte[] decode(String value) {
        return Base64.decode(value, Base64.NO_WRAP);
    }

    private static boolean constantTimeEquals(String left, String right) {
        if (left == null || right == null) return false;
        return MessageDigest.isEqual(
                left.getBytes(StandardCharsets.UTF_8), right.getBytes(StandardCharsets.UTF_8));
    }

    private CloudCrypto() {}
}

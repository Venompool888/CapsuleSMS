package io.github.venompool888.capsulesms.sync;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import io.github.venompool888.capsulesms.testutil.InMemorySharedPreferences;

import org.junit.Test;

public final class CloudSyncConfigTest {
    @Test public void showsTheNewerOfTheUploadAndPullErrors() {
        assertEquals("pull", CloudSyncConfig.newestError("upload", 10, "pull", 20));
        assertEquals("upload", CloudSyncConfig.newestError("upload", 30, "pull", 20));
    }

    @Test public void aClearedChannelDoesNotHideTheOther() {
        assertEquals("pull", CloudSyncConfig.newestError("", 0, "pull", 20));
        assertEquals("upload", CloudSyncConfig.newestError("upload", 10, "", 0));
        assertEquals("", CloudSyncConfig.newestError("", 0, "", 0));
    }

    @Test public void tofuPinningUsesSynchronousCommitAndDetectsMismatch() {
        InMemorySharedPreferences prefs = new InMemorySharedPreferences();
        CloudSyncConfig config = new CloudSyncConfig(prefs);

        assertEquals(CloudSyncConfig.PinStatus.PINNED_NEW,
                config.verifyOrPinPeerKey("dev-1", "a2V5LWE="));
        assertEquals(1, prefs.commitCount());
        assertEquals(CloudSyncConfig.PinStatus.MATCHED,
                config.verifyOrPinPeerKey("dev-1", "a2V5LWE="));
        assertEquals(CloudSyncConfig.PinStatus.MISMATCH,
                config.verifyOrPinPeerKey("dev-1", "a2V5LWI="));
        assertEquals("a2V5LWE=", config.pinnedPeerKey("dev-1"));

        String fpA = CloudSyncConfig.keyFingerprint("a2V5LWE=");
        String fpB = CloudSyncConfig.keyFingerprint("a2V5LWI=");
        assertEquals(19, fpA.length());
        assertNotEquals(fpA, fpB);
    }

    @Test public void markAuthRevokedPersistsSynchronouslyAndSurfacesError() {
        InMemorySharedPreferences prefs = new InMemorySharedPreferences();
        prefs.edit()
                .putString("server", "https://sync.example.com")
                .putString("device_id", "dev-1")
                .putString("token_iv", "aXY=")
                .putString("token_ciphertext", "Y3Q=")
                .commit();
        int before = prefs.commitCount();
        CloudSyncConfig config = new CloudSyncConfig(prefs);

        config.markAuthRevoked("授权已失效");
        assertTrue(prefs.commitCount() > before);
        assertTrue(config.isAuthRevoked());
        assertFalse(config.isConnected());
        assertEquals("授权已失效", config.lastError());

        config.clear();
        assertFalse(config.isAuthRevoked());
        assertEquals("", config.lastError());
    }
}

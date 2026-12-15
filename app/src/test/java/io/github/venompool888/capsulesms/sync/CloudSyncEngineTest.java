package io.github.venompool888.capsulesms.sync;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import io.github.venompool888.capsulesms.testutil.InMemorySharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class CloudSyncEngineTest {
    @Test public void recordsBadEnvelopeBeforeCompletionAndAppliesNextDelivery() throws Exception {
        List<String> steps = new ArrayList<>();

        assertFalse(CloudSyncEngine.completeDelivery(
                () -> { throw new CloudCrypto.InvalidEnvelopeException("bad envelope"); },
                steps::add, () -> steps.add("complete bad delivery")));
        assertTrue(CloudSyncEngine.completeDelivery(
                () -> steps.add("apply good delivery"),
                steps::add, () -> steps.add("complete good delivery")));

        assertEquals(List.of("bad envelope", "complete bad delivery", "apply good delivery",
                "complete good delivery"), steps);
    }

    @Test public void propagatesHttpAckFailureAfterRecordingBadEnvelope() {
        List<String> steps = new ArrayList<>();
        CloudSyncApi.ApiException unavailable = new CloudSyncApi.ApiException(503, "", "unavailable");

        assertSame(unavailable, assertThrows(CloudSyncApi.ApiException.class,
                () -> CloudSyncEngine.completeDelivery(
                        () -> { throw new CloudCrypto.InvalidEnvelopeException("bad envelope"); },
                        steps::add,
                        () -> {
                            steps.add("mark processed");
                            throw unavailable;
                        })));

        assertEquals(List.of("bad envelope", "mark processed"), steps);
    }

    @Test public void leavesDeliveryPendingWhenApplicationFails() {
        List<String> steps = new ArrayList<>();
        IOException unavailable = new IOException("local store unavailable");

        assertSame(unavailable, assertThrows(IOException.class,
                () -> CloudSyncEngine.completeDelivery(
                        () -> { throw unavailable; }, steps::add, () -> steps.add("complete delivery"))));

        assertTrue(steps.isEmpty());
    }

    @Test public void remoteSendIsOnlyCarriedOutShortlyAfterItWasRequested() {
        long now = 1_800_000_000_000L;
        assertFalse(CloudSyncEngine.isStaleRemoteSend(now - 60_000L, now));
        assertFalse(CloudSyncEngine.isStaleRemoteSend(now + 60_000L, now));
        assertTrue(CloudSyncEngine.isStaleRemoteSend(
                now - CloudSyncEngine.REMOTE_SEND_MAX_AGE_MS - 1, now));
        assertTrue(CloudSyncEngine.isStaleRemoteSend(0L, now));
        assertFalse(CloudSyncEngine.isStaleRemoteSend(
                now + CloudSyncEngine.REMOTE_SEND_MAX_FUTURE_MS, now));
        assertTrue(CloudSyncEngine.isStaleRemoteSend(
                now + CloudSyncEngine.REMOTE_SEND_MAX_FUTURE_MS + 1, now));
    }

    @Test public void retryLaterLeavesDeliveryUnacknowledged() {
        List<String> steps = new ArrayList<>();

        assertThrows(CloudSyncEngine.RetryLaterException.class,
                () -> CloudSyncEngine.completeDelivery(
                        () -> { throw new CloudSyncEngine.RetryLaterException("store busy"); },
                        steps::add, () -> steps.add("complete delivery")));

        assertTrue(steps.isEmpty());
    }

    @Test public void parseStateReadsAllowRemoteSendFromAndCanRemoteSendTo() throws Exception {
        JSONObject payload = new JSONObject()
                .put("currentDeviceId", "dev-self")
                .put("account", "alice")
                .put("devices", new JSONArray()
                        .put(new JSONObject()
                                .put("id", "dev-self")
                                .put("name", "Phone A")
                                .put("platform", "android-16")
                                .put("publicKey", "pk-self"))
                        .put(new JSONObject()
                                .put("id", "dev-peer")
                                .put("name", "Phone B")
                                .put("platform", "android-16")
                                .put("publicKey", "pk-peer")))
                .put("pushTo", new JSONArray().put("dev-peer"))
                .put("receiveFrom", new JSONArray())
                .put("allowRemoteSendFrom", new JSONArray().put("dev-peer"))
                .put("canRemoteSendTo", new JSONArray().put("dev-peer"));

        CloudSyncEngine.DeviceState state = CloudSyncEngine.parseState(payload);
        assertEquals(Set.of("dev-peer"), state.pushTo);
        assertTrue(state.receiveFrom.isEmpty());
        assertEquals(Set.of("dev-peer"), state.allowRemoteSendFrom);
        assertEquals(Set.of("dev-peer"), state.canRemoteSendTo);
    }

    @Test public void remoteSendRequiresExplicitAllowRemoteSendFromOptIn() throws Exception {
        CloudSyncEngine.Device peer = new CloudSyncEngine.Device(
                "dev-peer", "Peer Phone", "android-16", "pk-peer-1", 1_000L);
        CloudSyncEngine.DeviceState pushAndReceiveOnly = new CloudSyncEngine.DeviceState(
                "dev-self", "alice", List.of(peer),
                Set.of("dev-peer"), Set.of("dev-peer"),
                Set.of(), Set.of());

        // SMS is allowed when receiveFrom contains peer, but send_sms MUST be rejected.
        CloudSyncEngine.verifyPayloadAuthorized(pushAndReceiveOnly, peer, CloudSyncEngine.KIND_SMS);
        assertThrows(CloudSyncEngine.InvalidPayloadException.class,
                () -> CloudSyncEngine.verifyPayloadAuthorized(
                        pushAndReceiveOnly, peer, CloudSyncEngine.KIND_SEND_SMS));

        // Explicit opt-in grants send_sms; without receiveFrom, kind="sms" MUST still be rejected.
        CloudSyncEngine.DeviceState remoteSendOnly = new CloudSyncEngine.DeviceState(
                "dev-self", "alice", List.of(peer),
                Set.of("dev-peer"), Set.of(),
                Set.of("dev-peer"), Set.of());
        CloudSyncEngine.verifyIncomingSourceAllowed(remoteSendOnly, peer);
        CloudSyncEngine.verifyPayloadAuthorized(remoteSendOnly, peer, CloudSyncEngine.KIND_SEND_SMS);
        assertThrows(CloudSyncEngine.InvalidPayloadException.class,
                () -> CloudSyncEngine.verifyPayloadAuthorized(
                        remoteSendOnly, peer, CloudSyncEngine.KIND_SMS));

        // Unauthorized peer with neither receiveFrom nor allowRemoteSendFrom is rejected before decrypt.
        CloudSyncEngine.DeviceState unauthorized = new CloudSyncEngine.DeviceState(
                "dev-self", "alice", List.of(peer),
                Set.of("dev-peer"), Set.of(), Set.of(), Set.of());
        assertThrows(CloudSyncEngine.InvalidPayloadException.class,
                () -> CloudSyncEngine.verifyIncomingSourceAllowed(unauthorized, peer));
    }

    @Test public void tofuPinsPeerKeyAndRejectsSilentKeySwapWithoutAcking() throws Exception {
        InMemorySharedPreferences prefs = new InMemorySharedPreferences();
        CloudSyncConfig config = new CloudSyncConfig(prefs);
        CloudSyncEngine.Device original = new CloudSyncEngine.Device(
                "dev-peer", "Peer Phone", "android-16", "cGstdjEtb3JpZ2luYWw=", 1_000L);
        CloudSyncEngine.Device swapped = new CloudSyncEngine.Device(
                "dev-peer", "Peer Phone", "android-16", "cGstdjItc3dhcHBlZA==", 2_000L);

        // First sight pins key; repeated sight with same key passes.
        CloudSyncEngine.verifyPinnedPeerKey(config, original);
        CloudSyncEngine.verifyPinnedPeerKey(config, original);
        assertEquals("cGstdjEtb3JpZ2luYWw=", config.pinnedPeerKey("dev-peer"));

        // Silent server-side key replacement throws KeyPinMismatchException (RetryLaterException).
        CloudSyncEngine.KeyPinMismatchException mismatch = assertThrows(
                CloudSyncEngine.KeyPinMismatchException.class,
                () -> CloudSyncEngine.verifyPinnedPeerKey(config, swapped));
        assertTrue(mismatch.getMessage().contains(CloudSyncConfig.keyFingerprint(original.publicKey)));
        assertTrue(mismatch.getMessage().contains(CloudSyncConfig.keyFingerprint(swapped.publicKey)));
        // Pin MUST NOT be silently overwritten.
        assertEquals("cGstdjEtb3JpZ2luYWw=", config.pinnedPeerKey("dev-peer"));

        // KeyPinMismatchException leaves delivery unacknowledged via completeDelivery.
        List<String> steps = new ArrayList<>();
        assertThrows(CloudSyncEngine.KeyPinMismatchException.class,
                () -> CloudSyncEngine.completeDelivery(
                        () -> CloudSyncEngine.verifyPinnedPeerKey(config, swapped),
                        steps::add, () -> steps.add("ack")));
        assertTrue(steps.isEmpty());

        // Explicit user trust updates pin and allows subsequent verification.
        config.trustPeerKey("dev-peer", swapped.publicKey);
        CloudSyncEngine.verifyPinnedPeerKey(config, swapped);
    }

    @Test public void remoteSendDedupeWindowIsImmuneToSmsBurstEviction() {
        long now = 1_800_000_000_000L;
        assertTrue(CloudSyncEngine.REMOTE_SEND_DEDUPE_WINDOW_MS >= 35L * 60L * 1000L);

        Set<String> processedSms = new LinkedHashSet<>();
        Map<String, Long> processedRemoteSends = new LinkedHashMap<>();
        String sendEventId = "peer:reply:unique-1";

        CloudSyncEngine.addProcessed(processedSms, sendEventId);
        CloudSyncEngine.recordRemoteSendProcessed(processedRemoteSends, sendEventId, now);

        // Flood 600 regular SMS to evict the 500-entry SMS FIFO set completely.
        for (int i = 0; i < CloudSyncEngine.MAX_PROCESSED + 100; i++) {
            CloudSyncEngine.addProcessed(processedSms, "sms:" + i);
        }
        assertFalse(processedSms.contains(sendEventId));
        // Still blocked in the dedicated time-windowed remote-send store at +35 minutes.
        assertTrue(CloudSyncEngine.isRemoteSendProcessed(
                processedRemoteSends, sendEventId, now + 35L * 60L * 1000L));
        // Round-trips cleanly across serialization.
        String json = CloudSyncEngine.serializeProcessedRemoteSends(processedRemoteSends);
        Map<String, Long> reloaded = CloudSyncEngine.parseProcessedRemoteSends(
                json, now + 35L * 60L * 1000L);
        assertTrue(CloudSyncEngine.isRemoteSendProcessed(
                reloaded, sendEventId, now + 35L * 60L * 1000L));
        // Expires strictly after REMOTE_SEND_DEDUPE_WINDOW_MS.
        assertFalse(CloudSyncEngine.isRemoteSendProcessed(
                reloaded, sendEventId, now + CloudSyncEngine.REMOTE_SEND_DEDUPE_WINDOW_MS + 1));
    }

    @Test public void auditNotificationIdUsesDedicatedNonCollidingNamespace() {
        int id = CloudSyncEngine.auditNotificationId("peer:reply:123");
        assertTrue(id >= 0x20000000 && id <= 0x2FFFFFFF);
        assertNotEquals(0xCA553, id);
    }
}

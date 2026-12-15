package io.github.venompool888.capsulesms.sync;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ContentUris;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.provider.Telephony;
import android.telephony.SubscriptionInfo;
import android.telephony.SubscriptionManager;
import android.util.Log;

import io.github.venompool888.capsulesms.NotificationChannels;
import io.github.venompool888.capsulesms.R;
import io.github.venompool888.capsulesms.sms.CloudMessageOriginStore;
import io.github.venompool888.capsulesms.sms.SmsDeliverReceiver;
import io.github.venompool888.capsulesms.sms.SmsRepository;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

public final class CloudSyncEngine {
    private static final ExecutorService EXECUTOR = Executors.newFixedThreadPool(2);
    private static final String PROCESSED_PREFS = "cloud_sync_processed";
    private static final String PROCESSED_KEY = "event_ids";
    private static final String REMOTE_SEND_PROCESSED_KEY = "remote_send_event_ids";
    private static final int AUDIT_NOTIFICATION_NAMESPACE = 0x20000000;
    // A remote send is only carried out shortly after it was asked for, never days later when
    // the SIM comes back. Generous enough for clock differences between the two phones.
    static final long REMOTE_SEND_MAX_AGE_MS = 30 * 60 * 1000L;
    /** Matches the server's LIMIT on GET /api/v1/messages. */
    static final int PULL_PAGE_SIZE = 100;
    static final int MAX_PULL_PAGES = 10;
    static final int MAX_PROCESSED = 500;
    static final String KIND_SMS = "sms";
    static final String KIND_SEND_SMS = "send_sms";
    /** Clock skew allowed between devices; a command dated further ahead can't be trusted to expire. */
    static final long REMOTE_SEND_MAX_FUTURE_MS = 5 * 60 * 1000L;
    /**
     * Dedicated replay-protection retention window for remote send_sms commands (>= 35 min).
     * Never evicted by normal SMS bursts rolling over MAX_PROCESSED.
     */
    static final long REMOTE_SEND_DEDUPE_WINDOW_MS =
            REMOTE_SEND_MAX_AGE_MS + REMOTE_SEND_MAX_FUTURE_MS + 5 * 60 * 1000L;

    public interface ResultCallback<T> {
        void onResult(T value, Exception error);
    }

    public static final class Device {
        public final String id;
        public final String name;
        public final String platform;
        public final String publicKey;
        public final long lastSeenAt;

        Device(String id, String name, String platform, String publicKey, long lastSeenAt) {
            this.id = id;
            this.name = name;
            this.platform = platform;
            this.publicKey = publicKey;
            this.lastSeenAt = lastSeenAt;
        }

        boolean isReceiveOnly() {
            return "fluidcapsule-android".equals(platform);
        }
    }

    public static final class DeviceState {
        public final String currentDeviceId;
        public final String account;
        public final List<Device> devices;
        public final Set<String> pushTo;
        public final Set<String> receiveFrom;
        public final Set<String> allowRemoteSendFrom;
        public final Set<String> canRemoteSendTo;

        DeviceState(
                String currentDeviceId, String account, List<Device> devices,
                Set<String> pushTo, Set<String> receiveFrom) {
            this(currentDeviceId, account, devices, pushTo, receiveFrom,
                    new HashSet<>(), new HashSet<>());
        }

        DeviceState(
                String currentDeviceId, String account, List<Device> devices,
                Set<String> pushTo, Set<String> receiveFrom,
                Set<String> allowRemoteSendFrom, Set<String> canRemoteSendTo) {
            this.currentDeviceId = currentDeviceId;
            this.account = account;
            this.devices = devices;
            this.pushTo = pushTo;
            this.receiveFrom = receiveFrom;
            this.allowRemoteSendFrom = allowRemoteSendFrom;
            this.canRemoteSendTo = canRemoteSendTo;
        }
    }

    public static DeviceState connect(
            Context context, String rawServer, String username, String password,
            String enrollmentCode) throws Exception {
        String server = CloudSyncApi.normalizeServerForRuntime(context, rawServer);
        JSONObject request = new JSONObject()
                .put("deviceName", Build.MANUFACTURER + " " + Build.MODEL)
                .put("platform", "android-" + Build.VERSION.RELEASE)
                .put("publicKey", CloudCrypto.publicKeyBase64());
        if (enrollmentCode != null && !enrollmentCode.isBlank()) {
            request.put("enrollmentCode", enrollmentCode.trim().toUpperCase(Locale.ROOT));
        } else {
            request.put("username", username == null ? "" : username.trim());
            request.put("password", password == null ? "" : password);
        }
        JSONObject response = CloudSyncApi.connect(context, server, request);
        CloudSyncConfig config = new CloudSyncConfig(context);
        config.storeConnection(
                server, response.getString("deviceId"), response.getString("deviceToken"),
                response.optString("account", username));
        CloudSyncScheduler.schedulePeriodic(context);
        CloudSyncScheduler.scheduleImmediate(context);
        CloudSyncScheduler.startRealtime(context);
        return getDeviceState(context);
    }

    public static DeviceState getDeviceState(Context context) throws Exception {
        CloudSyncConfig config = connectedConfig(context);
        return parseState(context, CloudSyncApi.get(config, "/api/v1/devices"));
    }

    static DeviceState updateRoute(Context context, String deviceId, boolean push, boolean enabled)
            throws Exception {
        DeviceState current = getDeviceState(context);
        Device peer = current.devices.stream().filter(device -> device.id.equals(deviceId))
                .findFirst().orElseThrow(() -> new IllegalStateException(
                        context.getString(R.string.cloud_error_device_missing)));
        Set<String> routes = push ? current.pushTo : current.receiveFrom;
        if (enabled) {
            if (!push && peer.isReceiveOnly()) {
                throw new IllegalArgumentException(
                        context.getString(R.string.cloud_error_fluid_receive_only));
            }
            routes.add(deviceId);
        } else {
            routes.remove(deviceId);
            if (push) {
                current.allowRemoteSendFrom.remove(deviceId);
            }
        }
        current.devices.stream().filter(Device::isReceiveOnly)
                .forEach(device -> {
                    current.receiveFrom.remove(device.id);
                    current.allowRemoteSendFrom.remove(device.id);
                });
        return saveRoutes(context, current.pushTo, current.receiveFrom, current.allowRemoteSendFrom);
    }

    static DeviceState updateRemoteSendPermission(
            Context context, String deviceId, boolean enabled) throws Exception {
        DeviceState current = getDeviceState(context);
        Device peer = current.devices.stream().filter(device -> device.id.equals(deviceId))
                .findFirst().orElseThrow(() -> new IllegalStateException(
                        context.getString(R.string.cloud_error_device_missing)));
        if (enabled) {
            if (peer.isReceiveOnly()) {
                throw new IllegalArgumentException(
                        context.getString(R.string.cloud_error_fluid_no_remote_send));
            }
            if (!current.pushTo.contains(deviceId)) {
                throw new IllegalStateException(
                        context.getString(R.string.cloud_error_push_required_for_remote));
            }
            current.allowRemoteSendFrom.add(deviceId);
        } else {
            current.allowRemoteSendFrom.remove(deviceId);
        }
        return saveRoutes(context, current.pushTo, current.receiveFrom, current.allowRemoteSendFrom);
    }

    public static DeviceState saveRoutes(
            Context context, Set<String> pushTo, Set<String> receiveFrom) throws Exception {
        return saveRoutes(context, pushTo, receiveFrom, Set.of());
    }

    public static DeviceState saveRoutes(
            Context context, Set<String> pushTo, Set<String> receiveFrom,
            Set<String> allowRemoteSendFrom) throws Exception {
        CloudSyncConfig config = connectedConfig(context);
        Set<String> sanitizedAllow = new HashSet<>();
        if (allowRemoteSendFrom != null && pushTo != null) {
            for (String id : allowRemoteSendFrom) {
                if (pushTo.contains(id)) sanitizedAllow.add(id);
            }
        }
        JSONObject body = new JSONObject()
                .put("pushTo", new JSONArray(pushTo))
                .put("receiveFrom", new JSONArray(receiveFrom))
                .put("allowRemoteSendFrom", new JSONArray(sanitizedAllow));
        DeviceState state = parseState(context, CloudSyncApi.put(config, "/api/v1/sync-routes", body));
        CloudSyncScheduler.scheduleImmediate(context);
        CloudSyncScheduler.startRealtime(context);
        return state;
    }

    public static void uploadAsync(
            Context context, String address, String body, long timestamp,
            int subscriptionId, int type) {
        Context app = context.getApplicationContext();
        CloudSyncConfig config = new CloudSyncConfig(app);
        if (!config.isConnected()) return;
        String eventId = config.deviceId() + ":" + UUID.randomUUID();
        JSONObject pending = new JSONObject();
        try {
            pending.put("eventId", eventId)
                    .put("address", address)
                    .put("body", body)
                    .put("timestamp", timestamp)
                    .put("subscriptionId", subscriptionId)
                    .put("type", type);
            CloudSyncOutbox.enqueue(app, pending);
        } catch (Exception ignored) {
            return;
        }
        EXECUTOR.execute(() -> {
            try {
                flushOutbox(app);
            } catch (Exception ignored) {
                CloudSyncScheduler.scheduleImmediate(app);
            }
        });
    }

    public static int upload(
            Context context, String address, String body, long timestamp,
            int subscriptionId, int type) throws Exception {
        CloudSyncConfig config = connectedConfig(context);
        String eventId = config.deviceId() + ":" + UUID.randomUUID();
        return uploadEvent(context, config, getDeviceState(context), eventId,
                address, body, timestamp, subscriptionId, type);
    }

    public static synchronized int flushOutbox(Context context) throws Exception {
        CloudSyncConfig config = connectedConfig(context);
        long startedAt = System.currentTimeMillis();
        int uploaded = 0;
        // One device list per flush: a backlog of N messages used to cost N extra requests.
        DeviceState state = null;
        for (JSONObject event : CloudSyncOutbox.all(context)) {
            String eventId = event.getString("eventId");
            if (state == null) state = getDeviceState(context);
            try {
                uploadEvent(
                        context, config, state, eventId, event.getString("address"),
                        event.getString("body"), event.getLong("timestamp"),
                        event.optInt("subscriptionId", -1), event.getInt("type"));
                uploaded++;
            } catch (CloudSyncApi.RejectedEnvelopeException error) {
                config.recordError(CloudSyncConfig.UPLOAD,
                        context.getString(R.string.cloud_error_upload_skipped, error.getMessage()));
            }
            CloudSyncOutbox.remove(context, eventId);
        }
        config.clearErrorIfNoneSince(CloudSyncConfig.UPLOAD, startedAt);
        return uploaded;
    }

    private static int uploadEvent(
            Context context, CloudSyncConfig config, DeviceState state, String eventId,
            String address, String body, long timestamp, int subscriptionId, int type) throws Exception {
        List<Device> targets = new ArrayList<>();
        for (Device device : state.devices) {
            if (!state.pushTo.contains(device.id)) continue;
            // FluidCapsule only shows incoming SMS; don't copy sent messages to it.
            if (device.isReceiveOnly() && type != Telephony.Sms.MESSAGE_TYPE_INBOX) continue;
            if (!CloudCrypto.isUsablePublicKey(device.publicKey)) {
                // One device without a usable key must not hold up the whole outbox.
                config.recordError(CloudSyncConfig.UPLOAD,
                        context.getString(R.string.cloud_error_peer_no_usable_key, device.name));
                continue;
            }
            try {
                verifyPinnedPeerKey(config, device);
            } catch (KeyPinMismatchException mismatch) {
                config.recordError(CloudSyncConfig.UPLOAD, mismatch.getMessage());
                continue;
            }
            targets.add(device);
        }
        if (targets.isEmpty()) return 0;
        JSONObject payload = new JSONObject()
                .put("kind", KIND_SMS)
                .put("address", address)
                .put("body", body)
                .put("timestamp", timestamp)
                .put("subscriptionId", subscriptionId)
                .put("type", type);
        LineIdentity line = resolveLineIdentity(context, subscriptionId);
        if (line.number != null) payload.put("lineNumber", line.number);
        if (line.simSlot > 0) payload.put("simSlot", line.simSlot);
        JSONObject envelope = CloudCrypto.encrypt(context, eventId, payload, targets);
        JSONObject response = CloudSyncApi.postMessage(config,
                new JSONObject().put("eventId", eventId).put("envelope", envelope));
        return response.optJSONArray("acceptedTargets") == null
                ? 0 : response.getJSONArray("acceptedTargets").length();
    }

    public static synchronized int pull(Context context) throws Exception {
        CloudSyncConfig config = connectedConfig(context);
        long startedAt = System.currentTimeMillis();
        PullTimings timings = new PullTimings();
        long phase = System.nanoTime();
        DeviceState state = getDeviceState(context);
        timings.state += System.nanoTime() - phase;
        Map<String, Device> devices = new HashMap<>();
        for (Device device : state.devices) devices.put(device.id, device);
        Set<String> processed = loadProcessed(context);
        Map<String, Long> processedRemoteSends = loadProcessedRemoteSends(context, startedAt);
        boolean[] processedDirty = {false};
        List<Long> pendingAcks = new ArrayList<>();
        CloudCrypto.Session keys = new CloudCrypto.Session();
        SmsDuplicateIndex duplicates = new SmsDuplicateIndex((address, from, to) -> {
            List<SmsDuplicateIndex.Row> rows = new ArrayList<>();
            SmsRepository.forEachMessage(context, address, from, to,
                    (id, body, type, date) -> rows.add(new SmsDuplicateIndex.Row(id, body, type, date)));
            return rows;
        });
        IncomingNotificationBatch notifications = new IncomingNotificationBatch();
        int inserted = 0;
        RetryLaterException deferred = null;
        long cursor = 0;
        try {
            // The server returns at most 100 deliveries per page. Follow the cursor so a backlog
            // (or a run of deliveries left pending for retry) can't hide the messages behind it.
            for (int page = 0; page < MAX_PULL_PAGES; page++) {
                phase = System.nanoTime();
                JSONObject response = CloudSyncApi.get(config, "/api/v1/messages?after=" + cursor);
                timings.list += System.nanoTime() - phase;
                timings.pages++;
                JSONArray messages = response.optJSONArray("messages");
                if (messages == null || messages.length() == 0) break;
                for (int i = 0; i < messages.length(); i++) {
                    JSONObject message = messages.getJSONObject(i);
                    long deliveryId = message.getLong("deliveryId");
                    String eventId = message.getString("eventId");
                    timings.messages++;
                    long now = System.currentTimeMillis();
                    if (processed.contains(eventId)
                            || isRemoteSendProcessed(processedRemoteSends, eventId, now)) {
                        pendingAcks.add(deliveryId);
                        continue;
                    }
                    String[] kind = {null};
                    try {
                        if (completeDelivery(
                                context,
                                () -> kind[0] = applyDelivery(
                                        context, config, keys, state, devices, message,
                                        notifications, duplicates, timings),
                                reason -> config.recordError(CloudSyncConfig.PULL,
                                        context.getString(R.string.cloud_error_pull_skipped, deliveryId, reason)),
                                () -> {
                                    long remembered = System.nanoTime();
                                    addProcessed(processed, eventId);
                                    if (KIND_SEND_SMS.equals(kind[0])) {
                                        // A replayed send command would send the SMS twice: persist
                                        // into the dedicated time-windowed store and ack immediately.
                                        recordRemoteSendProcessed(
                                                processedRemoteSends, eventId, System.currentTimeMillis());
                                        saveProcessedState(context, processed, processedRemoteSends);
                                        timings.remember += System.nanoTime() - remembered;
                                        acknowledge(config, deliveryId, timings);
                                    } else {
                                        processedDirty[0] = true;
                                        pendingAcks.add(deliveryId);
                                        timings.remember += System.nanoTime() - remembered;
                                    }
                                })) {
                            inserted++;
                        }
                    } catch (RetryLaterException error) {
                        // Leave it unacknowledged for the next pull, but keep going so later
                        // messages are not stuck behind it.
                        config.recordError(CloudSyncConfig.PULL,
                                context.getString(R.string.cloud_error_pull_retry, deliveryId, error.getMessage()));
                        deferred = error;
                    }
                }
                // Save the de-duplication list before acknowledging, so anything the server
                // still redelivers is recognised.
                flushProcessed(context, processed, processedRemoteSends, processedDirty, timings);
                acknowledgeAll(config, pendingAcks, timings);
                // One change notification per page instead of one per inserted SMS.
                if (duplicates.takeAdded()) SmsRepository.notifySmsChanged(context);
                long next = response.optLong("nextCursor", cursor);
                if (messages.length() < PULL_PAGE_SIZE || next <= cursor) break;
                cursor = next;
            }
        } finally {
            // Also on failure: what was inserted before the error still gets its notification.
            flushProcessed(context, processed, processedRemoteSends, processedDirty, timings);
            try {
                acknowledgeAll(config, pendingAcks, timings);
            } catch (Exception ignored) {
                // Left pending on the server; the next pull recognises and acknowledges them.
            }
            if (duplicates.takeAdded()) SmsRepository.notifySmsChanged(context);
            postNotifications(context, notifications);
            keys.close();
        }
        timings.log(startedAt);
        // Fail the pull after the rest went through, so callers back off instead of
        // spinning on a delivery the server keeps reporting as pending.
        if (deferred != null) throw deferred;
        config.clearErrorIfNoneSince(CloudSyncConfig.PULL, startedAt);
        return inserted;
    }

    @FunctionalInterface
    interface DeliveryAction {
        void run() throws Exception;
    }

    static boolean completeDelivery(
            DeliveryAction apply, Consumer<String> recordError, DeliveryAction markProcessedAndAck)
            throws Exception {
        return completeDelivery(null, apply, recordError, markProcessedAndAck);
    }

    static boolean completeDelivery(
            Context context, DeliveryAction apply, Consumer<String> recordError,
            DeliveryAction markProcessedAndAck) throws Exception {
        boolean applied = false;
        try {
            apply.run();
            applied = true;
        } catch (CloudCrypto.InvalidEnvelopeException | InvalidPayloadException error) {
            recordError.accept(error.getMessage());
        } catch (JSONException error) {
            recordError.accept(str(context, R.string.cloud_error_invalid_format,
                    "Invalid envelope or SMS format"));
        }
        markProcessedAndAck.run();
        return applied;
    }

    static void verifyIncomingSourceAllowed(DeviceState state, Device source)
            throws CloudCrypto.InvalidEnvelopeException, InvalidPayloadException {
        verifyIncomingSourceAllowed(null, state, source);
    }

    static void verifyIncomingSourceAllowed(Context context, DeviceState state, Device source)
            throws CloudCrypto.InvalidEnvelopeException, InvalidPayloadException {
        if (source == null || source.publicKey == null || source.publicKey.isBlank()) {
            throw new CloudCrypto.InvalidEnvelopeException(str(
                    context, R.string.cloud_error_missing_sender_key,
                    "Could not find sender device public key"));
        }
        if (source.isReceiveOnly()) {
            throw new InvalidPayloadException(str(
                    context, R.string.cloud_error_fluid_ignored,
                    "FluidCapsule only receives SMS; ignored message from it"));
        }
        if (!state.receiveFrom.contains(source.id) && !state.allowRemoteSendFrom.contains(source.id)) {
            throw new InvalidPayloadException(str(
                    context, R.string.cloud_error_not_authorized_receive_any,
                    "Not authorized to receive sync messages from \"%1$s\"", source.name));
        }
    }

    static void verifyPinnedPeerKey(CloudSyncConfig config, Device peer)
            throws CloudCrypto.InvalidEnvelopeException, KeyPinMismatchException {
        if (peer == null || peer.publicKey == null || peer.publicKey.isBlank()) {
            throw new CloudCrypto.InvalidEnvelopeException(config.string(
                    R.string.cloud_error_missing_sender_key,
                    "Could not find sender device public key"));
        }
        CloudSyncConfig.PinStatus status = config.verifyOrPinPeerKey(peer.id, peer.publicKey);
        if (status == CloudSyncConfig.PinStatus.INVALID_KEY) {
            throw new CloudCrypto.InvalidEnvelopeException(config.string(
                    R.string.cloud_error_missing_sender_key,
                    "Could not find sender device public key"));
        }
        if (status == CloudSyncConfig.PinStatus.MISMATCH) {
            String expectedFp = CloudSyncConfig.keyFingerprint(config.pinnedPeerKey(peer.id));
            String actualFp = CloudSyncConfig.keyFingerprint(peer.publicKey);
            throw new KeyPinMismatchException(config.string(
                    R.string.cloud_error_key_pin_mismatch,
                    "Encryption public key for \"%1$s\" changed (was %2$s, now %3$s). Sync blocked; verify and re-trust in Cloud Sync settings.",
                    peer.name, expectedFp, actualFp));
        }
    }

    static void verifyPayloadAuthorized(DeviceState state, Device source, String kind)
            throws InvalidPayloadException {
        verifyPayloadAuthorized(null, state, source, kind);
    }

    static void verifyPayloadAuthorized(Context context, DeviceState state, Device source, String kind)
            throws InvalidPayloadException {
        if (KIND_SMS.equals(kind)) {
            if (!state.receiveFrom.contains(source.id)) {
                throw new InvalidPayloadException(str(
                        context, R.string.cloud_error_not_authorized_receive_sms,
                        "Not authorized to receive SMS from \"%1$s\"", source.name));
            }
            return;
        }
        if (KIND_SEND_SMS.equals(kind)) {
            if (!state.allowRemoteSendFrom.contains(source.id)) {
                throw new InvalidPayloadException(str(
                        context, R.string.cloud_error_not_authorized_remote_send,
                        "\"%1$s\" is not authorized to send SMS remotely via this phone",
                        source.name));
            }
            return;
        }
        throw new InvalidPayloadException(str(
                context, R.string.cloud_error_unsupported_kind,
                "Unsupported sync message type"));
    }

    /** Applies one delivery and returns its payload kind. */
    private static String applyDelivery(
            Context context, CloudSyncConfig config, CloudCrypto.Session keys, DeviceState state,
            Map<String, Device> devices, JSONObject message,
            IncomingNotificationBatch notifications, SmsDuplicateIndex duplicates,
            PullTimings timings) throws Exception {
        Device source = devices.get(message.getString("sourceDeviceId"));
        verifyIncomingSourceAllowed(context, state, source);
        verifyPinnedPeerKey(config, source);
        String eventId = message.getString("eventId");
        long started = System.nanoTime();
        JSONObject payload = CloudCrypto.decrypt(
                context, keys, eventId, state.currentDeviceId, source.publicKey,
                message.getJSONObject("envelope"));
        long decrypted = System.nanoTime();
        timings.decrypt += decrypted - started;
        String kind = processPayload(context, state, payload, source, eventId, notifications, duplicates, timings);
        timings.apply += System.nanoTime() - decrypted;
        return kind;
    }

    /**
     * Retires this device on the server (token and routes), then forgets the connection
     * locally. The local side always disconnects; returns false only if the server could
     * not be told, so the device is still listed there until revoked on the web.
     */
    public static boolean disconnect(Context context) {
        CloudSyncConfig config = new CloudSyncConfig(context);
        boolean revoked = !config.hasStoredConnection() || config.isAuthRevoked();
        if (!revoked && config.isConnected()) {
            try {
                CloudSyncApi.post(config, "/api/v1/devices/self/revoke", new JSONObject());
                revoked = true;
            } catch (CloudSyncApi.ApiException error) {
                // 401: the token was already revoked, which is the state we wanted.
                revoked = error.status == 401;
            } catch (Exception offlineOrOldServer) {
                revoked = false;
            }
        }
        config.clear();
        CloudSyncScheduler.cancel(context);
        return revoked;
    }

    public static void syncAsync(Context context, ResultCallback<Integer> callback) {
        Context app = context.getApplicationContext();
        EXECUTOR.execute(() -> {
            try {
                callback.onResult(pull(app), null);
            } catch (Exception error) {
                callback.onResult(0, error);
            }
        });
    }

    public static void sendRemoteAsync(
            Context context, CloudMessageOriginStore.Origin route,
            String address, String body, ResultCallback<Boolean> callback) {
        Context app = context.getApplicationContext();
        EXECUTOR.execute(() -> {
            try {
                callback.onResult(sendRemote(app, route, address, body), null);
            } catch (Exception error) {
                callback.onResult(false, error);
            }
        });
    }

    static boolean sendRemote(
            Context context, CloudMessageOriginStore.Origin route,
            String address, String body) throws Exception {
        if (route == null || route.deviceId == null || route.subscriptionId < 0) {
            throw new IllegalArgumentException(
                    context.getString(R.string.cloud_error_no_remote_route));
        }
        if (address == null || address.isBlank() || address.length() > 512
                || body == null || body.isBlank() || body.length() > 60_000) {
            throw new IllegalArgumentException(
                    context.getString(R.string.cloud_error_invalid_sms_content));
        }
        CloudSyncConfig config = connectedConfig(context);
        DeviceState state = getDeviceState(context);
        Device target = null;
        for (Device device : state.devices) {
            if (route.deviceId.equals(device.id)) {
                target = device;
                break;
            }
        }
        if (target == null) {
            throw new IllegalStateException(
                    context.getString(R.string.cloud_error_source_device_missing));
        }
        if (target.isReceiveOnly()) {
            throw new IllegalStateException(
                    context.getString(R.string.cloud_error_fluid_no_remote_send));
        }
        if (!state.canRemoteSendTo.contains(target.id)) {
            throw new SecurityException(context.getString(
                    R.string.cloud_error_remote_not_enabled_on_peer, target.name));
        }
        try {
            verifyPinnedPeerKey(config, target);
        } catch (KeyPinMismatchException mismatch) {
            throw new SecurityException(mismatch.getMessage(), mismatch);
        }
        String eventId = config.deviceId() + ":reply:" + UUID.randomUUID();
        JSONObject payload = new JSONObject()
                .put("kind", KIND_SEND_SMS)
                .put("address", address)
                .put("body", body)
                .put("subscriptionId", route.subscriptionId)
                .put("requestedAt", System.currentTimeMillis());
        JSONObject envelope = CloudCrypto.encrypt(context, eventId, payload, List.of(target));
        JSONObject response = CloudSyncApi.postMessage(config, new JSONObject()
                .put("eventId", eventId)
                .put("targetDeviceId", target.id)
                .put("envelope", envelope));
        JSONArray accepted = response.optJSONArray("acceptedTargets");
        if (accepted == null || accepted.length() != 1
                || !target.id.equals(accepted.optString(0))) {
            throw new SecurityException(
                    context.getString(R.string.cloud_error_server_rejected_route));
        }
        CloudSyncScheduler.startRealtime(context);
        return true;
    }

    private static String processPayload(Context context, DeviceState state, JSONObject payload,
            Device source, String eventId, IncomingNotificationBatch notifications,
            SmsDuplicateIndex duplicates, PullTimings timings) throws Exception {
        String kind = payload.optString("kind");
        verifyPayloadAuthorized(context, state, source, kind);
        if (KIND_SMS.equals(kind)) {
            insertPayload(context, payload, source, notifications, duplicates, timings);
            return kind;
        }
        if (KIND_SEND_SMS.equals(kind)) {
            executeRemoteSend(context, source, payload, eventId);
            return kind;
        }
        throw new InvalidPayloadException(context.getString(R.string.cloud_error_unsupported_kind));
    }

    private static void executeRemoteSend(
            Context context, Device source, JSONObject payload, String eventId)
            throws InvalidPayloadException {
        if (isStaleRemoteSend(payload.optLong("requestedAt", 0L), System.currentTimeMillis())) {
            throw new InvalidPayloadException(
                    context.getString(R.string.cloud_error_remote_cmd_expired));
        }
        String address = payload.optString("address", "").trim();
        String body = payload.optString("body", "");
        int subscriptionId = payload.optInt("subscriptionId", -1);
        if (address.isBlank() || address.length() > 512 || body.isBlank()
                || body.length() > 60_000 || subscriptionId < 0) {
            throw new InvalidPayloadException(
                    context.getString(R.string.cloud_error_remote_cmd_invalid));
        }
        if (!isActiveSubscription(context, subscriptionId)) {
            throw new InvalidPayloadException(
                    context.getString(R.string.cloud_error_remote_sim_unavailable));
        }
        boolean dispatched = io.github.venompool888.capsulesms.sms.SmsSender.send(
                context, address, body, subscriptionId, (success, result) -> {});
        if (!dispatched) {
            throw new InvalidPayloadException(
                    context.getString(R.string.cloud_error_remote_dispatch_failed));
        }
        notifyRemoteSendAudit(context, source, address, body, eventId);
    }

    private static void notifyRemoteSendAudit(
            Context context, Device source, String address, String body, String eventId) {
        try {
            NotificationManager manager = context.getSystemService(NotificationManager.class);
            if (manager == null) return;
            NotificationChannels.ensureRemoteSendAudit(context);

            String deviceName = source != null && source.name != null && !source.name.isBlank()
                    ? source.name : context.getString(R.string.remote_device_fallback);
            String trimmedBody = body == null ? "" : body.trim();
            String preview = trimmedBody.length() > 120
                    ? trimmedBody.substring(0, 120) + "…" : trimmedBody;
            String summary = context.getString(R.string.cloud_audit_summary, deviceName, address);
            String detail = context.getString(R.string.cloud_audit_detail, deviceName, address, preview);

            Intent open = new Intent(context, CloudSyncActivity.class);
            PendingIntent content = PendingIntent.getActivity(
                    context, auditNotificationId(eventId), open,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            Notification notification = new Notification.Builder(context, NotificationChannels.REMOTE_SEND_AUDIT)
                    .setSmallIcon(R.drawable.ic_notification)
                    .setContentTitle(context.getString(R.string.cloud_audit_title))
                    .setContentText(summary)
                    .setStyle(new Notification.BigTextStyle().bigText(detail))
                    .setContentIntent(content)
                    .setAutoCancel(true)
                    .build();
            manager.notify(auditNotificationId(eventId), notification);
        } catch (RuntimeException error) {
            Log.w("CapsuleCloudSync", "Could not post remote send audit notification", error);
        }
    }

    static int auditNotificationId(String eventId) {
        int hash = eventId == null ? 0 : eventId.hashCode();
        return AUDIT_NOTIFICATION_NAMESPACE | (hash & 0x0FFFFFFF);
    }

    static boolean isStaleRemoteSend(long requestedAt, long now) {
        return requestedAt <= 0 || now - requestedAt > REMOTE_SEND_MAX_AGE_MS
                || requestedAt - now > REMOTE_SEND_MAX_FUTURE_MS;
    }

    private static void insertPayload(Context context, JSONObject payload, Device source,
            IncomingNotificationBatch notifications, SmsDuplicateIndex duplicates,
            PullTimings timings) throws Exception {
        String address = payload.getString("address");
        String body = payload.getString("body");
        long timestamp = payload.getLong("timestamp");
        int type = payload.getInt("type");
        CloudMessageOriginStore.Origin origin = new CloudMessageOriginStore.Origin(
                source.id, source.name, payload.optInt("subscriptionId", -1),
                payload.optString("lineNumber", null), payload.optInt("simSlot", -1));
        if (address.isBlank() || address.length() > 512 || body.length() > 60_000
                || (type != Telephony.Sms.MESSAGE_TYPE_INBOX
                && type != Telephony.Sms.MESSAGE_TYPE_SENT)) {
            throw new InvalidPayloadException(
                    context.getString(R.string.cloud_error_invalid_sync_payload));
        }
        long phase = System.nanoTime();
        long existingId = duplicates.find(address, body, type, timestamp);
        timings.findDuplicate += System.nanoTime() - phase;
        if (existingId >= 0) {
            phase = System.nanoTime();
            new CloudMessageOriginStore(context).put(existingId, origin);
            timings.origin += System.nanoTime() - phase;
            return;
        }
        phase = System.nanoTime();
        Uri saved;
        // Subscription IDs belong to the source phone and are not portable. Passing an
        // OPPO SIM ID to Pixel can make the target SmsProvider reject the insert.
        int targetSubscriptionId = -1;
        if (type == Telephony.Sms.MESSAGE_TYPE_SENT) {
            saved = SmsRepository.saveSent(context, address, body, timestamp, targetSubscriptionId, false);
        } else {
            saved = SmsRepository.saveIncoming(context, address, body, timestamp, targetSubscriptionId, false);
        }
        timings.insert += System.nanoTime() - phase;
        // Checked before notifying, so a retried delivery doesn't notify twice.
        if (saved == null) {
            throw new RetryLaterException(
                    context.getString(R.string.cloud_error_sms_db_write_failed));
        }
        long savedId = ContentUris.parseId(saved);
        duplicates.add(address, body, type, timestamp, savedId);
        if (type == Telephony.Sms.MESSAGE_TYPE_INBOX) {
            notifications.add(address, body, origin.displayLabel(context));
        }
        phase = System.nanoTime();
        new CloudMessageOriginStore(context).put(savedId, origin);
        timings.origin += System.nanoTime() - phase;
    }

    private static LineIdentity resolveLineIdentity(Context context, int subscriptionId) {
        if (subscriptionId < 0 || context.checkSelfPermission(Manifest.permission.READ_PHONE_STATE)
                != PackageManager.PERMISSION_GRANTED) return new LineIdentity(null, -1);
        try {
            SubscriptionManager manager = context.getSystemService(SubscriptionManager.class);
            List<SubscriptionInfo> active = manager.getActiveSubscriptionInfoList();
            if (active == null) return new LineIdentity(null, -1);
            for (SubscriptionInfo info : active) {
                if (info.getSubscriptionId() != subscriptionId) continue;
                String number = null;
                if (context.checkSelfPermission(Manifest.permission.READ_PHONE_NUMBERS)
                        == PackageManager.PERMISSION_GRANTED) {
                    number = Build.VERSION.SDK_INT >= 33
                            ? manager.getPhoneNumber(subscriptionId) : info.getNumber();
                    if ((number == null || number.isBlank()) && info.getNumber() != null) {
                        number = info.getNumber();
                    }
                }
                return new LineIdentity(number, info.getSimSlotIndex() + 1);
            }
        } catch (SecurityException ignored) {}
        return new LineIdentity(null, -1);
    }

    private static boolean isActiveSubscription(Context context, int subscriptionId) {
        if (subscriptionId < 0 || context.checkSelfPermission(Manifest.permission.READ_PHONE_STATE)
                != PackageManager.PERMISSION_GRANTED) return false;
        try {
            SubscriptionManager manager = context.getSystemService(SubscriptionManager.class);
            List<SubscriptionInfo> active = manager.getActiveSubscriptionInfoList();
            if (active == null) return false;
            for (SubscriptionInfo info : active) {
                if (info.getSubscriptionId() == subscriptionId && info.getSimSlotIndex() >= 0) {
                    return true;
                }
            }
        } catch (SecurityException ignored) {}
        return false;
    }

    private static final class LineIdentity {
        final String number;
        final int simSlot;

        LineIdentity(String number, int simSlot) {
            this.number = number == null || number.isBlank() ? null : number.trim();
            this.simSlot = simSlot;
        }
    }

    static final class InvalidPayloadException extends Exception {
        InvalidPayloadException(String message) {
            super(message);
        }
    }

    /** A delivery that failed for a local reason that may clear up; retried on a later pull. */
    static class RetryLaterException extends Exception {
        RetryLaterException(String message) {
            super(message);
        }
    }

    static final class KeyPinMismatchException extends RetryLaterException {
        KeyPinMismatchException(String message) {
            super(message);
        }
    }

    private static void acknowledge(CloudSyncConfig config, long deliveryId, PullTimings timings)
            throws Exception {
        long started = System.nanoTime();
        try {
            CloudSyncApi.post(config, "/api/v1/messages/" + deliveryId + "/ack", new JSONObject());
        } catch (CloudSyncApi.ApiException error) {
            if (error.status != 404) throw error;
        } finally {
            timings.ack += System.nanoTime() - started;
            timings.ackRequests++;
        }
    }

    /** Whether the server has the batch ack route; servers before it answer 404. */
    private static volatile boolean batchAckUnsupported = false;

    static final int MAX_ACK_BATCH = 500;

    private static void acknowledgeAll(CloudSyncConfig config, List<Long> deliveryIds,
            PullTimings timings) throws Exception {
        while (!deliveryIds.isEmpty()) {
            if (batchAckUnsupported) {
                acknowledge(config, deliveryIds.get(0), timings);
                deliveryIds.remove(0);
                continue;
            }
            List<Long> batch = deliveryIds.subList(0, Math.min(MAX_ACK_BATCH, deliveryIds.size()));
            long started = System.nanoTime();
            try {
                CloudSyncApi.post(config, "/api/v1/messages/ack",
                        new JSONObject().put("deliveryIds", new JSONArray(batch)));
                batch.clear();
            } catch (CloudSyncApi.ApiException error) {
                if (error.status != 404 && error.status != 405) throw error;
                batchAckUnsupported = true;
            } finally {
                timings.ack += System.nanoTime() - started;
                timings.ackRequests++;
            }
        }
    }

    /** Where a pull spends its time, logged once per pull with counts only (no message data). */
    static final class PullTimings {
        int pages;
        int messages;
        long state;
        long list;
        long decrypt;
        long apply;
        // Parts of apply, for SMS payloads.
        long findDuplicate;
        long insert;
        long origin;
        long remember;
        long ack;
        int ackRequests;

        void log(long startedAtMillis) {
            if (messages == 0) return;
            Log.i("CapsuleCloudSync", "pull timing n=" + messages + " pages=" + pages
                    + " totalMs=" + (System.currentTimeMillis() - startedAtMillis)
                    + " stateMs=" + ms(state) + " listMs=" + ms(list)
                    + " decryptMs=" + ms(decrypt) + " applyMs=" + ms(apply)
                    + " (findMs=" + ms(findDuplicate) + " insertMs=" + ms(insert)
                    + " originMs=" + ms(origin) + ")"
                    + " rememberMs=" + ms(remember) + " ackMs=" + ms(ack)
                    + " ackRequests=" + ackRequests);
        }

        private static long ms(long nanos) {
            return nanos / 1_000_000L;
        }
    }

    static DeviceState parseState(JSONObject json) throws Exception {
        return parseState(null, json);
    }

    static DeviceState parseState(Context context, JSONObject json) throws Exception {
        List<Device> devices = new ArrayList<>();
        JSONArray values = json.getJSONArray("devices");
        String unnamed = str(context, R.string.unnamed_device, "Unnamed device");
        for (int i = 0; i < values.length(); i++) {
            JSONObject value = values.getJSONObject(i);
            devices.add(new Device(
                    value.getString("id"), value.optString("name", unnamed),
                    value.optString("platform", ""),
                    value.isNull("publicKey") ? "" : value.optString("publicKey", ""),
                    value.optLong("lastSeenAt", 0L)));
        }
        return new DeviceState(
                json.getString("currentDeviceId"), json.optString("account", ""), devices,
                stringSet(json.optJSONArray("pushTo")),
                stringSet(json.optJSONArray("receiveFrom")),
                stringSet(json.optJSONArray("allowRemoteSendFrom")),
                stringSet(json.optJSONArray("canRemoteSendTo")));
    }

    private static Set<String> stringSet(JSONArray array) {
        Set<String> result = new HashSet<>();
        if (array == null) return result;
        for (int i = 0; i < array.length(); i++) {
            String value = array.optString(i, "");
            if (!value.isBlank()) result.add(value);
        }
        return result;
    }

    private static CloudSyncConfig connectedConfig(Context context) {
        CloudSyncConfig config = new CloudSyncConfig(context);
        if (!config.isConnected()) {
            throw new IllegalStateException(context.getString(R.string.cloud_error_not_connected));
        }
        return config;
    }

    private static Set<String> loadProcessed(Context context) {
        Set<String> result = new LinkedHashSet<>();
        String raw = context.getSharedPreferences(PROCESSED_PREFS, Context.MODE_PRIVATE)
                .getString(PROCESSED_KEY, "[]");
        try {
            JSONArray values = new JSONArray(raw);
            for (int i = 0; i < values.length(); i++) result.add(values.getString(i));
        } catch (Exception ignored) {}
        return result;
    }

    private static Map<String, Long> loadProcessedRemoteSends(Context context, long now) {
        String raw = context.getSharedPreferences(PROCESSED_PREFS, Context.MODE_PRIVATE)
                .getString(REMOTE_SEND_PROCESSED_KEY, "{}");
        return parseProcessedRemoteSends(raw, now);
    }

    static Map<String, Long> parseProcessedRemoteSends(String raw, long now) {
        Map<String, Long> result = new LinkedHashMap<>();
        if (raw == null || raw.isBlank()) return result;
        try {
            JSONObject obj = new JSONObject(raw);
            Iterator<String> keys = obj.keys();
            while (keys.hasNext()) {
                String id = keys.next();
                long recordedAt = obj.optLong(id, 0L);
                if (recordedAt > 0 && now - recordedAt <= REMOTE_SEND_DEDUPE_WINDOW_MS) {
                    result.put(id, recordedAt);
                }
            }
        } catch (Exception ignored) {}
        return result;
    }

    static String serializeProcessedRemoteSends(Map<String, Long> processedRemoteSends) {
        JSONObject obj = new JSONObject();
        for (Map.Entry<String, Long> entry : processedRemoteSends.entrySet()) {
            try {
                obj.put(entry.getKey(), entry.getValue());
            } catch (Exception ignored) {}
        }
        return obj.toString();
    }

    static boolean isRemoteSendProcessed(
            Map<String, Long> processedRemoteSends, String eventId, long now) {
        if (eventId == null || processedRemoteSends == null) return false;
        Long recordedAt = processedRemoteSends.get(eventId);
        if (recordedAt == null) return false;
        if (now - recordedAt > REMOTE_SEND_DEDUPE_WINDOW_MS) {
            processedRemoteSends.remove(eventId);
            return false;
        }
        return true;
    }

    static void recordRemoteSendProcessed(
            Map<String, Long> processedRemoteSends, String eventId, long now) {
        Iterator<Map.Entry<String, Long>> it = processedRemoteSends.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<String, Long> entry = it.next();
            if (now - entry.getValue() > REMOTE_SEND_DEDUPE_WINDOW_MS) {
                it.remove();
            }
        }
        processedRemoteSends.put(eventId, now);
    }

    static void addProcessed(Set<String> processed, String eventId) {
        processed.remove(eventId);
        processed.add(eventId);
        while (processed.size() > MAX_PROCESSED) {
            String first = processed.iterator().next();
            processed.remove(first);
        }
    }

    private static void flushProcessed(
            Context context, Set<String> processed, Map<String, Long> processedRemoteSends,
            boolean[] dirty, PullTimings timings) {
        if (!dirty[0]) return;
        long started = System.nanoTime();
        saveProcessedState(context, processed, processedRemoteSends);
        dirty[0] = false;
        timings.remember += System.nanoTime() - started;
    }

    private static void postNotifications(Context context, IncomingNotificationBatch notifications) {
        for (IncomingNotificationBatch.Entry entry : notifications.drain()) {
            SmsDeliverReceiver.notifyIncoming(context, entry.address, entry.body, entry.label);
        }
    }

    private static void saveProcessedState(
            Context context, Set<String> processed, Map<String, Long> processedRemoteSends) {
        JSONArray values = new JSONArray();
        for (String value : processed) values.put(value);
        SharedPreferences prefs = context.getSharedPreferences(PROCESSED_PREFS, Context.MODE_PRIVATE);
        SharedPreferences.Editor editor = prefs.edit()
                .putString(PROCESSED_KEY, values.toString())
                .putString(REMOTE_SEND_PROCESSED_KEY,
                        serializeProcessedRemoteSends(processedRemoteSends));
        if (!editor.commit()) {
            throw new IllegalStateException(
                    context.getString(R.string.cloud_error_save_dedupe_failed));
        }
    }

    private static String str(Context context, int resId, String fallback, Object... args) {
        if (context != null) {
            return args.length == 0 ? context.getString(resId) : context.getString(resId, args);
        }
        return args.length == 0 ? fallback : String.format(Locale.ROOT, fallback, args);
    }

    private CloudSyncEngine() {}
}

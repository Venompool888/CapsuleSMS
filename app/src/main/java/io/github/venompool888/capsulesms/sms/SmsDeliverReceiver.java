package io.github.venompool888.capsulesms.sms;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.provider.BlockedNumberContract;
import android.provider.Telephony;
import android.telephony.SmsMessage;
import android.telephony.SubscriptionManager;
import android.util.Log;

import io.github.venompool888.capsulesms.MainActivity;
import io.github.venompool888.capsulesms.NotificationChannels;
import io.github.venompool888.capsulesms.R;
import io.github.venompool888.capsulesms.sync.CloudSyncEngine;

import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class SmsDeliverReceiver extends BroadcastReceiver {
    private static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor();
    static final int INCOMING_NOTIFICATION_NAMESPACE = 0x10000000;

    @Override public void onReceive(Context context, Intent intent) {
        if (intent == null || !Telephony.Sms.Intents.SMS_DELIVER_ACTION.equals(intent.getAction())) {
            return;
        }
        SmsMessage[] messages = Telephony.Sms.Intents.getMessagesFromIntent(intent);
        if (messages == null || messages.length == 0) return;
        String address = null;
        long timestamp = 0L;
        StringBuilder body = new StringBuilder();
        for (SmsMessage message : messages) {
            if (message == null) continue;
            if (address == null) address = message.getDisplayOriginatingAddress();
            if (timestamp == 0L) timestamp = message.getTimestampMillis();
            String part = message.getDisplayMessageBody();
            if (part != null) body.append(part);
        }
        final Context appContext = context.getApplicationContext();
        final boolean hasAddress = address != null && !address.isBlank();
        final String resolvedAddress = hasAddress ? address : appContext.getString(R.string.unknown_number);
        final String resolvedBody = body.toString();
        final long resolvedTimestamp = timestamp > 0L ? timestamp : System.currentTimeMillis();
        final int subscriptionId = intent.getIntExtra(
                SubscriptionManager.EXTRA_SUBSCRIPTION_INDEX,
                SubscriptionManager.INVALID_SUBSCRIPTION_ID);
        final PendingResult pending = goAsync();
        EXECUTOR.execute(() -> {
            try {
                if (hasAddress && isBlockedNumber(appContext, resolvedAddress)) {
                    return;
                }
                SmsRepository.saveIncoming(
                        appContext, resolvedAddress, resolvedBody, resolvedTimestamp, subscriptionId);
                notifyIncoming(appContext, resolvedAddress, resolvedBody);
                CloudSyncEngine.uploadAsync(
                        appContext, resolvedAddress, resolvedBody, resolvedTimestamp,
                        subscriptionId, Telephony.Sms.MESSAGE_TYPE_INBOX);
            } catch (RuntimeException error) {
                Log.e("CapsuleSMS", "Failed handling incoming SMS broadcast", error);
            } finally {
                pending.finish();
            }
        });
    }

    private static boolean isBlockedNumber(Context context, String address) {
        if (address == null || address.isBlank()) return false;
        try {
            return BlockedNumberContract.canCurrentUserBlockNumbers(context)
                    && BlockedNumberContract.isBlocked(context, address);
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    static String joinMessageParts(String... parts) {
        if (parts == null) return "";
        StringBuilder out = new StringBuilder();
        for (String part : parts) {
            if (part != null) out.append(part);
        }
        return out.toString();
    }

    static void simulateIncoming(Context context, String address, String body) {
        simulateIncoming(context, address, body, SubscriptionManager.INVALID_SUBSCRIPTION_ID);
    }

    static void simulateIncoming(
            Context context, String address, String body, int subscriptionId) {
        long timestamp = System.currentTimeMillis();
        SmsRepository.saveIncoming(context, address, body, timestamp, subscriptionId);
        notifyIncoming(context, address, body);
        CloudSyncEngine.uploadAsync(
                context, address, body, timestamp, subscriptionId,
                Telephony.Sms.MESSAGE_TYPE_INBOX);
    }

    public static void notifyIncoming(Context context, String address, String body) {
        notifyIncoming(context, address, body, null);
    }

    public static void notifyIncoming(
            Context context, String address, String body, String receivingLine) {
        String safeAddress = address == null || address.isBlank()
                ? context.getString(R.string.unknown_number) : address;
        String safeBody = body == null ? "" : body;
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager == null) return;
        NotificationChannels.ensureIncomingSms(context);
        int notificationId = incomingNotificationId(safeAddress);
        Intent open = new Intent(context, MainActivity.class)
                .setAction(Intent.ACTION_SENDTO)
                .setData(Uri.parse("smsto:" + Uri.encode(safeAddress)));
        PendingIntent content = PendingIntent.getActivity(
                context, notificationId, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder notification = new Notification.Builder(context, NotificationChannels.INCOMING_SMS)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(receivingLine == null
                        ? safeAddress : safeAddress + " · " + receivingLine)
                .setContentText(safeBody)
                .setStyle(new Notification.BigTextStyle().bigText(safeBody))
                .setContentIntent(content)
                .setAutoCancel(true);

        OtpParser.Result otp = OtpParser.parse(safeBody);
        if (otp.status() == OtpParser.Result.Status.SUCCESS) {
            Intent copy = new Intent(context, CopyOtpReceiver.class)
                    .setAction(CopyOtpReceiver.ACTION_COPY_OTP)
                    .putExtra(CopyOtpReceiver.EXTRA_OTP, otp.code());
            int requestCode = incomingNotificationId(safeAddress + "\u0000" + otp.code());
            PendingIntent copyAction = PendingIntent.getBroadcast(
                    context, requestCode, copy,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            notification.addAction(new Notification.Action.Builder(
                    R.drawable.ic_copy_code, otp.code(), copyAction).build());
        }

        try {
            manager.notify(notificationId, notification.build());
        } catch (RuntimeException error) {
            Log.w("CapsuleSMS", "Could not post incoming SMS notification", error);
        }
    }

    /** Clears the new-SMS notification once the conversation has been opened and read. */
    public static void cancelIncoming(Context context, String address) {
        if (address == null || address.isBlank()) return;
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager != null) {
            manager.cancel(incomingNotificationId(address));
        }
    }

    /**
     * Deterministic notification ID scoped to the incoming-SMS namespace [0x10000000..0x1FFFFFFF],
     * guaranteeing no collisions with foreground service, audit, or sync alert notification IDs.
     */
    static int incomingNotificationId(String address) {
        String key = address == null ? "" : address.trim().toLowerCase(Locale.ROOT);
        // FNV-1a 32-bit for low collision rate across short numeric sender strings.
        int hash = 0x811c9dc5;
        for (int i = 0; i < key.length(); i++) {
            hash ^= key.charAt(i);
            hash *= 0x01000193;
        }
        return INCOMING_NOTIFICATION_NAMESPACE | (hash & 0x0FFFFFFF);
    }
}

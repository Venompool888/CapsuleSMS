package io.github.venompool888.capsulesms;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;

/**
 * Centralizes all notification channel registrations so per-app locale changes refresh
 * every channel name and description consistently.
 */
public final class NotificationChannels {
    public static final String INCOMING_SMS = "incoming_sms";
    public static final String MMS_TRANSFER = "mms_transfer";
    public static final String CLOUD_SYNC_CONNECTION = "cloud_sync_connection";
    public static final String CLOUD_SYNC_ALERTS = "cloud_sync_alerts";
    public static final String REMOTE_SEND_AUDIT = "remote_send_audit";

    private NotificationChannels() {}

    public static void ensureAll(Context context) {
        ensureIncomingSms(context);
        ensureMmsTransfer(context);
        ensureCloudSyncConnection(context);
        ensureCloudSyncAlerts(context);
        ensureRemoteSendAudit(context);
    }

    public static void ensureIncomingSms(Context context) {
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager == null) return;
        manager.createNotificationChannel(new NotificationChannel(
                INCOMING_SMS,
                context.getString(R.string.channel_incoming_sms_name),
                NotificationManager.IMPORTANCE_HIGH));
    }

    public static void ensureMmsTransfer(Context context) {
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager == null) return;
        manager.createNotificationChannel(new NotificationChannel(
                MMS_TRANSFER,
                context.getString(R.string.channel_mms_transfer_name),
                NotificationManager.IMPORTANCE_DEFAULT));
    }

    public static void ensureCloudSyncConnection(Context context) {
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager == null) return;
        NotificationChannel channel = new NotificationChannel(
                CLOUD_SYNC_CONNECTION,
                context.getString(R.string.channel_cloud_sync_connection_name),
                NotificationManager.IMPORTANCE_MIN);
        channel.setDescription(context.getString(R.string.channel_cloud_sync_connection_desc));
        channel.setShowBadge(false);
        manager.createNotificationChannel(channel);
    }

    public static void ensureCloudSyncAlerts(Context context) {
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager == null) return;
        NotificationChannel channel = new NotificationChannel(
                CLOUD_SYNC_ALERTS,
                context.getString(R.string.channel_cloud_sync_alerts_name),
                NotificationManager.IMPORTANCE_HIGH);
        channel.setDescription(context.getString(R.string.channel_cloud_sync_alerts_desc));
        manager.createNotificationChannel(channel);
    }

    public static void ensureRemoteSendAudit(Context context) {
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager == null) return;
        NotificationChannel channel = new NotificationChannel(
                REMOTE_SEND_AUDIT,
                context.getString(R.string.channel_remote_send_audit_name),
                NotificationManager.IMPORTANCE_HIGH);
        channel.setDescription(context.getString(R.string.channel_remote_send_audit_desc));
        manager.createNotificationChannel(channel);
    }
}

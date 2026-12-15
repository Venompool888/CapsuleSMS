package io.github.venompool888.capsulesms.sync;

import android.app.ForegroundServiceStartNotAllowedException;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.IBinder;
import android.util.Log;

import io.github.venompool888.capsulesms.MainActivity;
import io.github.venompool888.capsulesms.R;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/** Maintains an authenticated long-poll so self-hosted servers can wake this device in seconds. */
public final class CloudRealtimeService extends Service {
    private static final String CHANNEL_ID = "cloud_sync_connection";
    private static final String ALERT_CHANNEL_ID = "cloud_sync_alerts";
    private static final int NOTIFICATION_ID = 0xCA553;
    private static final int AUTH_REVOKED_NOTIFICATION_ID = 0x30000001;
    private static final int WAIT_SECONDS = 25;

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final AtomicBoolean running = new AtomicBoolean(false);
    private boolean foregroundStarted;

    @Override public void onCreate() {
        super.onCreate();
        createChannel();
        try {
            startForeground(NOTIFICATION_ID, notification("云同步已连接"));
            foregroundStarted = true;
        } catch (ForegroundServiceStartNotAllowedException error) {
            Log.w("CapsuleCloudSync", "Foreground service start disallowed by system", error);
            CloudSyncScheduler.scheduleImmediate(this);
            stopSelf();
        } catch (IllegalStateException | SecurityException error) {
            Log.w("CapsuleCloudSync", "Could not enter foreground mode", error);
            CloudSyncScheduler.scheduleImmediate(this);
            stopSelf();
        }
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (!foregroundStarted || !new CloudSyncConfig(this).isConnected()) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (running.compareAndSet(false, true)) executor.execute(this::runLoop);
        return START_STICKY;
    }

    private void runLoop() {
        long retryMs = 1_000L;
        try {
            while (!Thread.currentThread().isInterrupted()
                    && new CloudSyncConfig(this).isConnected()) {
                CloudSyncConfig config = new CloudSyncConfig(this);
                try {
                    CloudSyncEngine.flushOutbox(this);
                    CloudSyncEngine.pull(this);
                    retryMs = 1_000L;
                    updateNotification("云同步已连接");
                    if (CloudSyncApi.waitForMessages(config, WAIT_SECONDS)) {
                        CloudSyncEngine.pull(this);
                    }
                } catch (CloudSyncApi.ApiException error) {
                    if (error.isAuthRevoked()) {
                        handleAuthRevoked(this, error);
                        stopSelf();
                        return;
                    }
                    updateNotification("云同步重连中");
                    if (!sleep(retryMs)) return;
                    retryMs = Math.min(15_000L, retryMs * 2L);
                } catch (Exception error) {
                    updateNotification("云同步重连中");
                    if (!sleep(retryMs)) return;
                    retryMs = Math.min(15_000L, retryMs * 2L);
                }
            }
        } finally {
            running.set(false);
        }
    }

    static void handleAuthRevoked(Context context, CloudSyncApi.ApiException error) {
        String message = "设备授权已被服务器撤销或停用（HTTP " + error.status + "），请重新连接";
        new CloudSyncConfig(context).markAuthRevoked(message);
        CloudSyncScheduler.cancel(context);
        postAuthRevokedNotification(context, message);
    }

    private static void postAuthRevokedNotification(Context context, String message) {
        try {
            NotificationManager manager = context.getSystemService(NotificationManager.class);
            if (manager == null) return;
            NotificationChannel channel = new NotificationChannel(
                    ALERT_CHANNEL_ID, "云同步安全提醒", NotificationManager.IMPORTANCE_HIGH);
            channel.setDescription("云同步授权失效或安全状态变更提醒");
            manager.createNotificationChannel(channel);
            Intent open = new Intent(context, CloudSyncActivity.class);
            PendingIntent content = PendingIntent.getActivity(
                    context, AUTH_REVOKED_NOTIFICATION_ID, open,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            Notification alert = new Notification.Builder(context, ALERT_CHANNEL_ID)
                    .setSmallIcon(R.drawable.ic_notification)
                    .setContentTitle("云同步已暂停")
                    .setContentText(message)
                    .setStyle(new Notification.BigTextStyle().bigText(message))
                    .setContentIntent(content)
                    .setAutoCancel(true)
                    .build();
            manager.notify(AUTH_REVOKED_NOTIFICATION_ID, alert);
        } catch (RuntimeException error) {
            Log.w("CapsuleCloudSync", "Could not post auth-revoked notification", error);
        }
    }

    private boolean sleep(long durationMs) {
        try {
            Thread.sleep(durationMs);
            return true;
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private void createChannel() {
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (manager == null) return;
        NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID, "云同步连接", NotificationManager.IMPORTANCE_MIN);
        channel.setDescription("保持设备间短信秒级同步");
        channel.setShowBadge(false);
        manager.createNotificationChannel(channel);
    }

    private Notification notification(String status) {
        Intent open = new Intent(this, MainActivity.class);
        PendingIntent content = PendingIntent.getActivity(
                this, 0, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle("胶囊短信")
                .setContentText(status)
                .setContentIntent(content)
                .setCategory(Notification.CATEGORY_SERVICE)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .build();
    }

    private void updateNotification(String status) {
        try {
            NotificationManager manager = getSystemService(NotificationManager.class);
            if (manager != null) {
                manager.notify(NOTIFICATION_ID, notification(status));
            }
        } catch (RuntimeException ignored) {}
    }

    @Override public void onDestroy() {
        executor.shutdownNow();
        running.set(false);
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) {
        return null;
    }
}

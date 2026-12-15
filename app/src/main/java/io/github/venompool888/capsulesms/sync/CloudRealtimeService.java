package io.github.venompool888.capsulesms.sync;

import android.app.ForegroundServiceStartNotAllowedException;
import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.IBinder;
import android.util.Log;

import io.github.venompool888.capsulesms.MainActivity;
import io.github.venompool888.capsulesms.NotificationChannels;
import io.github.venompool888.capsulesms.R;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/** Maintains an authenticated long-poll so self-hosted servers can wake this device in seconds. */
public final class CloudRealtimeService extends Service {
    private static final int NOTIFICATION_ID = 0xCA553;
    private static final int AUTH_REVOKED_NOTIFICATION_ID = 0x30000001;
    private static final int WAIT_SECONDS = 25;

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final AtomicBoolean running = new AtomicBoolean(false);
    private boolean foregroundStarted;

    @Override public void onCreate() {
        super.onCreate();
        NotificationChannels.ensureCloudSyncConnection(this);
        try {
            startForeground(NOTIFICATION_ID, notification(getString(R.string.cloud_service_connected)));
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
                    updateNotification(getString(R.string.cloud_service_connected));
                    if (CloudSyncApi.waitForMessages(config, WAIT_SECONDS)) {
                        CloudSyncEngine.pull(this);
                    }
                } catch (CloudSyncApi.ApiException error) {
                    if (error.isAuthRevoked()) {
                        handleAuthRevoked(this, error);
                        stopSelf();
                        return;
                    }
                    updateNotification(getString(R.string.cloud_service_reconnecting));
                    if (!sleep(retryMs)) return;
                    retryMs = Math.min(15_000L, retryMs * 2L);
                } catch (Exception error) {
                    updateNotification(getString(R.string.cloud_service_reconnecting));
                    if (!sleep(retryMs)) return;
                    retryMs = Math.min(15_000L, retryMs * 2L);
                }
            }
        } finally {
            running.set(false);
        }
    }

    static void handleAuthRevoked(Context context, CloudSyncApi.ApiException error) {
        String message = context.getString(R.string.cloud_auth_revoked_message, error.status);
        new CloudSyncConfig(context).markAuthRevoked(message);
        CloudSyncScheduler.cancel(context);
        postAuthRevokedNotification(context, message);
    }

    private static void postAuthRevokedNotification(Context context, String message) {
        try {
            NotificationManager manager = context.getSystemService(NotificationManager.class);
            if (manager == null) return;
            NotificationChannels.ensureCloudSyncAlerts(context);
            Intent open = new Intent(context, CloudSyncActivity.class);
            PendingIntent content = PendingIntent.getActivity(
                    context, AUTH_REVOKED_NOTIFICATION_ID, open,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            Notification alert = new Notification.Builder(context, NotificationChannels.CLOUD_SYNC_ALERTS)
                    .setSmallIcon(R.drawable.ic_notification)
                    .setContentTitle(context.getString(R.string.cloud_auth_revoked_title))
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

    private Notification notification(String status) {
        Intent open = new Intent(this, MainActivity.class);
        PendingIntent content = PendingIntent.getActivity(
                this, 0, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, NotificationChannels.CLOUD_SYNC_CONNECTION)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(getString(R.string.app_name))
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

package io.github.venompool888.capsulesms.sync;

import android.app.job.JobParameters;
import android.app.job.JobService;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class CloudSyncJobService extends JobService {
    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    @Override public boolean onStartJob(JobParameters params) {
        executor.execute(() -> {
            boolean retry = false;
            try {
                CloudSyncConfig config = new CloudSyncConfig(this);
                if (config.isConnected()) {
                    CloudSyncEngine.flushOutbox(this);
                    CloudSyncEngine.pull(this);
                } else if (config.isAuthRevoked()) {
                    CloudSyncScheduler.cancel(this);
                }
            } catch (CloudSyncApi.ApiException error) {
                if (error.isAuthRevoked()) {
                    CloudRealtimeService.handleAuthRevoked(this, error);
                    retry = false;
                } else {
                    retry = true;
                }
            } catch (Exception error) {
                retry = true;
            }
            jobFinished(params, retry);
        });
        return true;
    }

    @Override public boolean onStopJob(JobParameters params) {
        return !new CloudSyncConfig(this).isAuthRevoked();
    }

    @Override public void onDestroy() {
        executor.shutdownNow();
        super.onDestroy();
    }
}

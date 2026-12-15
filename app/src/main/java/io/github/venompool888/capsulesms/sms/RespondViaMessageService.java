package io.github.venompool888.capsulesms.sms;

import android.app.Service;
import android.content.Intent;
import android.os.IBinder;
import android.telephony.SubscriptionManager;

public final class RespondViaMessageService extends Service {
    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        SmsUriParser.Parsed parsed = SmsUriParser.fromIntent(intent);
        if (parsed.address != null && !parsed.address.isBlank()
                && parsed.body != null && !parsed.body.isBlank()) {
            SmsSender.send(this, parsed.address, parsed.body,
                    SubscriptionManager.getDefaultSmsSubscriptionId(),
                    (success, message) -> stopSelf(startId));
        } else {
            stopSelf(startId);
        }
        return START_NOT_STICKY;
    }

    @Override public IBinder onBind(Intent intent) {
        return null;
    }
}

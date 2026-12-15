package io.github.venompool888.capsulesms.sms;

import android.app.PendingIntent;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.provider.Telephony;
import android.telephony.SmsManager;
import android.telephony.SubscriptionManager;

import io.github.venompool888.capsulesms.R;

import java.util.ArrayList;
import java.util.Objects;

public final class SmsSender {
    private static final String PREFS = "sms_sender_prefs";
    private static final String KEY_DELIVERY_REPORTS = "delivery_reports_enabled";

    public interface Callback {
        void onResult(boolean success, String message);
    }

    public static boolean isDeliveryReportEnabled(Context context) {
        return context.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getBoolean(KEY_DELIVERY_REPORTS, false);
    }

    public static void setDeliveryReportEnabled(Context context, boolean enabled) {
        context.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_DELIVERY_REPORTS, enabled)
                .apply();
    }

    public static boolean send(
            Context context, String address, String body, int subscriptionId, Callback callback) {
        if (address == null || address.isBlank() || body == null || body.isEmpty()) {
            callback.onResult(false, context.getString(R.string.sms_error_empty));
            return false;
        }
        SmsManager manager = context.getSystemService(SmsManager.class);
        if (manager == null) {
            callback.onResult(false, context.getString(R.string.sms_error_no_service));
            return false;
        }
        if (subscriptionId != SubscriptionManager.INVALID_SUBSCRIPTION_ID) {
            manager = manager.createForSubscriptionId(subscriptionId);
        }
        ArrayList<String> parts = manager.divideMessage(body);
        if (parts == null || parts.isEmpty()) {
            callback.onResult(false, context.getString(R.string.sms_error_divide_failed));
            return false;
        }
        long timestamp = System.currentTimeMillis();
        long messageId = SmsRepository.queueOutgoing(
                context, address, body, timestamp, subscriptionId);
        if (messageId < 0) {
            callback.onResult(false, context.getString(R.string.sms_error_outbox_failed));
            return false;
        }
        boolean requestDelivery = isDeliveryReportEnabled(context);
        try {
            ArrayList<PendingIntent> sentIntents = new ArrayList<>(parts.size());
            ArrayList<PendingIntent> deliveredIntents = requestDelivery
                    ? new ArrayList<>(parts.size()) : null;
            for (int i = 0; i < parts.size(); i++) {
                sentIntents.add(statusIntent(context, SmsStatusReceiver.ACTION_SENT,
                        messageId, i, parts.size(), requestDelivery, false));
                if (requestDelivery) {
                    // FLAG_MUTABLE is required so Android's telephony stack can fill "pdu" and "format".
                    deliveredIntents.add(statusIntent(context, SmsStatusReceiver.ACTION_DELIVERED,
                            messageId, i, parts.size(), true, true));
                }
            }
            if (parts.size() == 1) {
                manager.sendTextMessage(address, null, parts.get(0),
                        sentIntents.get(0),
                        deliveredIntents == null ? null : deliveredIntents.get(0));
            } else {
                manager.sendMultipartTextMessage(
                        address, null, parts, sentIntents, deliveredIntents);
            }
            callback.onResult(true, context.getString(R.string.sms_status_sending));
            return true;
        } catch (RuntimeException error) {
            ContentValues values = new ContentValues();
            values.put(Telephony.Sms.TYPE, Telephony.Sms.MESSAGE_TYPE_FAILED);
            values.put(Telephony.Sms.STATUS, Telephony.Sms.STATUS_FAILED);
            context.getContentResolver().update(
                    Uri.withAppendedPath(Telephony.Sms.CONTENT_URI, Long.toString(messageId)),
                    values, null, null);
            SmsRepository.notifySmsChanged(context);
            String detail = error.getMessage();
            if (detail == null || detail.isBlank()) detail = error.getClass().getSimpleName();
            callback.onResult(false, context.getString(R.string.sms_error_send_failed, detail));
            return false;
        }
    }

    private static PendingIntent statusIntent(
            Context context, String action, long messageId, int part, int count,
            boolean deliveryRequested, boolean mutable) {
        Intent intent = new Intent(context, SmsStatusReceiver.class)
                .setAction(action)
                .setData(Uri.parse("capsulesms://status/"
                        + action.substring(action.lastIndexOf('.') + 1)
                        + "/" + messageId + "/" + part))
                .putExtra(SmsStatusReceiver.EXTRA_MESSAGE_ID, messageId)
                .putExtra(SmsStatusReceiver.EXTRA_PART_INDEX, part)
                .putExtra(SmsStatusReceiver.EXTRA_PART_COUNT, count)
                .putExtra(SmsStatusReceiver.EXTRA_DELIVERY_REQUESTED, deliveryRequested);
        int requestCode = Objects.hash(action, messageId, part);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT
                | (mutable ? PendingIntent.FLAG_MUTABLE : PendingIntent.FLAG_IMMUTABLE);
        return PendingIntent.getBroadcast(context, requestCode, intent, flags);
    }

    private SmsSender() {}
}

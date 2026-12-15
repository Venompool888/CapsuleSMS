package io.github.venompool888.capsulesms.sms;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.provider.Telephony;
import android.telephony.SmsMessage;

import io.github.venompool888.capsulesms.sync.CloudSyncEngine;

/** Persists per-part SMS sent and delivery callbacks even if the UI process is recreated. */
public final class SmsStatusReceiver extends BroadcastReceiver {
    public static final String ACTION_SENT =
            "io.github.venompool888.capsulesms.action.SMS_SENT";
    public static final String ACTION_DELIVERED =
            "io.github.venompool888.capsulesms.action.SMS_DELIVERED";
    static final String EXTRA_MESSAGE_ID = "message_id";
    static final String EXTRA_PART_INDEX = "part_index";
    static final String EXTRA_PART_COUNT = "part_count";
    static final String EXTRA_DELIVERY_REQUESTED = "delivery_requested";

    enum DeliveryOutcome {
        DELIVERED,
        PENDING,
        FAILED
    }

    @Override public void onReceive(Context context, Intent intent) {
        String action = intent == null ? null : intent.getAction();
        if (!ACTION_SENT.equals(action) && !ACTION_DELIVERED.equals(action)) return;
        long messageId = intent.getLongExtra(EXTRA_MESSAGE_ID, -1L);
        int part = intent.getIntExtra(EXTRA_PART_INDEX, 0);
        int count = Math.max(1, intent.getIntExtra(EXTRA_PART_COUNT, 1));
        if (messageId < 0 || part < 0 || part >= count) return;

        SmsSendStatusStore store = new SmsSendStatusStore(context);
        if (ACTION_SENT.equals(action)) {
            boolean deliveryRequested = intent.getBooleanExtra(EXTRA_DELIVERY_REQUESTED, false);
            boolean success = getResultCode() == Activity.RESULT_OK;
            SmsSendStatusStore.Aggregate aggregate = store.recordSent(
                    messageId, part, count, success, getResultCode());
            if (aggregate.complete) {
                ContentValues values = new ContentValues();
                values.put(Telephony.Sms.TYPE, aggregate.success
                        ? Telephony.Sms.MESSAGE_TYPE_SENT : Telephony.Sms.MESSAGE_TYPE_FAILED);
                values.put(Telephony.Sms.STATUS, aggregate.success
                        ? (deliveryRequested ? Telephony.Sms.STATUS_PENDING : Telephony.Sms.STATUS_NONE)
                        : Telephony.Sms.STATUS_FAILED);
                values.put(Telephony.Sms.ERROR_CODE, aggregate.success ? 0 : aggregate.errorCode);
                update(context, messageId, values);
                if (aggregate.success && store.claimUpload(messageId)) {
                    uploadSent(context, messageId);
                }
                if (!aggregate.success || !deliveryRequested) {
                    store.clear(messageId);
                }
            }
        } else {
            Integer tpStatus = extractTpStatus(intent);
            DeliveryOutcome outcome = classifyDeliveryStatus(getResultCode(), tpStatus);
            if (outcome == DeliveryOutcome.PENDING) {
                ContentValues values = new ContentValues();
                values.put(Telephony.Sms.STATUS, Telephony.Sms.STATUS_PENDING);
                update(context, messageId, values);
                return;
            }
            boolean success = outcome == DeliveryOutcome.DELIVERED;
            int errorCode = success ? 0 : (tpStatus != null ? tpStatus : getResultCode());
            SmsSendStatusStore.Aggregate aggregate = store.recordDelivered(
                    messageId, part, count, success, errorCode);
            if (aggregate.complete) {
                ContentValues values = new ContentValues();
                values.put(Telephony.Sms.STATUS, aggregate.success
                        ? Telephony.Sms.STATUS_COMPLETE : Telephony.Sms.STATUS_FAILED);
                if (!aggregate.success) values.put(Telephony.Sms.ERROR_CODE, aggregate.errorCode);
                update(context, messageId, values);
                store.clear(messageId);
            }
        }
    }

    @SuppressWarnings("deprecation")
    private static Integer extractTpStatus(Intent intent) {
        byte[] pdu = intent.getByteArrayExtra("pdu");
        if (pdu == null || pdu.length == 0) return null;
        String format = intent.getStringExtra("format");
        try {
            SmsMessage message = format != null && !format.isBlank()
                    ? SmsMessage.createFromPdu(pdu, format)
                    : SmsMessage.createFromPdu(pdu);
            return message == null ? null : message.getStatus();
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    /**
     * Classifies an SMS delivery report using the broadcast result code and PDU TP-Status
     * (3GPP TS 23.040 §9.2.3.15 for GSM/3GPP and 3GPP2 C.S0015 for CDMA).
     */
    static DeliveryOutcome classifyDeliveryStatus(int resultCode, Integer tpStatus) {
        if (resultCode != Activity.RESULT_OK || tpStatus == null) {
            return DeliveryOutcome.FAILED;
        }
        int status = tpStatus;
        if (status < 0) return DeliveryOutcome.FAILED;
        // 3GPP2/CDMA encodes error class in bits 24-25 (status >= 0x10000).
        if (status >= 0x10000) {
            int errorClass = (status >> 24) & 0x03;
            if (errorClass == 0) return DeliveryOutcome.DELIVERED;
            if (errorClass == 2) return DeliveryOutcome.PENDING;
            return DeliveryOutcome.FAILED;
        }
        // 3GPP TS 23.040 GSM TP-Status:
        // 0x00..0x1F: completed/delivered; 0x20..0x3F: temporary error, still retrying;
        // 0x40..0x7F: permanent error or SC gave up.
        if (status <= 0x1F) return DeliveryOutcome.DELIVERED;
        if (status <= 0x3F) return DeliveryOutcome.PENDING;
        return DeliveryOutcome.FAILED;
    }

    private static void update(Context context, long messageId, ContentValues values) {
        Uri uri = Uri.withAppendedPath(Telephony.Sms.CONTENT_URI, Long.toString(messageId));
        context.getContentResolver().update(uri, values, null, null);
        context.getContentResolver().notifyChange(Telephony.Sms.CONTENT_URI, null);
    }

    private static void uploadSent(Context context, long messageId) {
        Uri uri = Uri.withAppendedPath(Telephony.Sms.CONTENT_URI, Long.toString(messageId));
        try (Cursor cursor = context.getContentResolver().query(uri,
                new String[]{"address", "body", "date", "sub_id"}, null, null, null)) {
            if (cursor == null || !cursor.moveToFirst()) return;
            CloudSyncEngine.uploadAsync(context, cursor.getString(0), cursor.getString(1),
                    cursor.getLong(2), cursor.getInt(3), Telephony.Sms.MESSAGE_TYPE_SENT);
        }
    }
}

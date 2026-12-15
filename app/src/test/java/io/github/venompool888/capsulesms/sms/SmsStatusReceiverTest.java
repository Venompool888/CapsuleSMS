package io.github.venompool888.capsulesms.sms;

import static org.junit.Assert.assertEquals;

import android.app.Activity;

import org.junit.Test;

public final class SmsStatusReceiverTest {
    @Test public void gsmTpStatusZeroAndCompletedRangeMarkDelivered() {
        assertEquals(SmsStatusReceiver.DeliveryOutcome.DELIVERED,
                SmsStatusReceiver.classifyDeliveryStatus(Activity.RESULT_OK, 0x00));
        assertEquals(SmsStatusReceiver.DeliveryOutcome.DELIVERED,
                SmsStatusReceiver.classifyDeliveryStatus(Activity.RESULT_OK, 0x01));
        assertEquals(SmsStatusReceiver.DeliveryOutcome.DELIVERED,
                SmsStatusReceiver.classifyDeliveryStatus(Activity.RESULT_OK, 0x1F));
    }

    @Test public void gsmTemporaryErrorRangeStaysPending() {
        assertEquals(SmsStatusReceiver.DeliveryOutcome.PENDING,
                SmsStatusReceiver.classifyDeliveryStatus(Activity.RESULT_OK, 0x20));
        assertEquals(SmsStatusReceiver.DeliveryOutcome.PENDING,
                SmsStatusReceiver.classifyDeliveryStatus(Activity.RESULT_OK, 0x3F));
    }

    @Test public void gsmPermanentFailureRejectsResultOkBlindDelivery() {
        assertEquals(SmsStatusReceiver.DeliveryOutcome.FAILED,
                SmsStatusReceiver.classifyDeliveryStatus(Activity.RESULT_OK, 0x40));
        assertEquals(SmsStatusReceiver.DeliveryOutcome.FAILED,
                SmsStatusReceiver.classifyDeliveryStatus(Activity.RESULT_OK, 0x45));
        assertEquals(SmsStatusReceiver.DeliveryOutcome.FAILED,
                SmsStatusReceiver.classifyDeliveryStatus(Activity.RESULT_OK, 0x7F));
    }

    @Test public void missingPduOrNonOkResultNeverMarksDelivered() {
        assertEquals(SmsStatusReceiver.DeliveryOutcome.FAILED,
                SmsStatusReceiver.classifyDeliveryStatus(Activity.RESULT_OK, null));
        assertEquals(SmsStatusReceiver.DeliveryOutcome.FAILED,
                SmsStatusReceiver.classifyDeliveryStatus(Activity.RESULT_OK, -1));
        assertEquals(SmsStatusReceiver.DeliveryOutcome.FAILED,
                SmsStatusReceiver.classifyDeliveryStatus(Activity.RESULT_CANCELED, 0x00));
    }

    @Test public void cdmaErrorClassMapsDeliveredPendingAndFailed() {
        assertEquals(SmsStatusReceiver.DeliveryOutcome.DELIVERED,
                SmsStatusReceiver.classifyDeliveryStatus(Activity.RESULT_OK, 0x00010000));
        assertEquals(SmsStatusReceiver.DeliveryOutcome.PENDING,
                SmsStatusReceiver.classifyDeliveryStatus(Activity.RESULT_OK, 0x02010000));
        assertEquals(SmsStatusReceiver.DeliveryOutcome.FAILED,
                SmsStatusReceiver.classifyDeliveryStatus(Activity.RESULT_OK, 0x03010000));
    }
}

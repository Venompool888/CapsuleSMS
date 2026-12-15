package io.github.venompool888.capsulesms.sms;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public final class SmsDeliverReceiverTest {
    @Test public void joinMessagePartsIgnoresNullPartsWithoutAppendingLiteralNull() {
        assertEquals("hello world", SmsDeliverReceiver.joinMessageParts("hello ", null, "world"));
        assertEquals("", SmsDeliverReceiver.joinMessageParts(null, null));
    }

    @Test public void incomingNotificationIdIsDeterministicAndScopedToNamespace() {
        int idA = SmsDeliverReceiver.incomingNotificationId("+61400000000");
        int idASpaced = SmsDeliverReceiver.incomingNotificationId("  +61400000000  ");
        int idB = SmsDeliverReceiver.incomingNotificationId("10086");

        assertEquals(idA, idASpaced);
        assertNotEquals(idA, idB);
        assertTrue(idA >= SmsDeliverReceiver.INCOMING_NOTIFICATION_NAMESPACE);
        assertTrue(idA <= 0x1FFFFFFF);
        // Must never collide with CloudRealtimeService foreground notification ID 0xCA553.
        assertNotEquals(0xCA553, idA);
        assertNotEquals(0xCA553, idB);
    }
}

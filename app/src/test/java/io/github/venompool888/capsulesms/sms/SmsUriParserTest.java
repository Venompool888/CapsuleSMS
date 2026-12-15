package io.github.venompool888.capsulesms.sms;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public final class SmsUriParserTest {
    @Test public void separatesAddressAndBodyQueryOnSmsto() {
        SmsUriParser.Parsed parsed = SmsUriParser.parse(
                "smsto:+123456?body=hello", null, null);
        assertEquals("+123456", parsed.address);
        assertEquals("hello", parsed.body);
    }

    @Test public void decodesPercentEncodedBodyAndPreservesPlusInPhoneNumber() {
        SmsUriParser.Parsed parsed = SmsUriParser.parse(
                "sms:+61400000000?foo=bar&body=Hi%20there%21+100%25", null, null);
        assertEquals("+61400000000", parsed.address);
        assertEquals("Hi there! 100%", parsed.body);
    }

    @Test public void decodesPercentEncodedAddressAndUtf8Body() {
        SmsUriParser.Parsed parsed = SmsUriParser.parse(
                "smsto:%2B15551234?body=%E4%BD%A0%E5%A5%BD%20a%2Bb", null, null);
        assertEquals("+15551234", parsed.address);
        assertEquals("你好 a+b", parsed.body);
    }

    @Test public void stripsHierarchicalSlashesAndFallsBackToIntentExtras() {
        SmsUriParser.Parsed parsed = SmsUriParser.parse(
                "sms://+8613800000000", "draft from extra", "ignored");
        assertEquals("+8613800000000", parsed.address);
        assertEquals("draft from extra", parsed.body);

        SmsUriParser.Parsed textFallback = SmsUriParser.parse(
                "mms:+8613800000000", null, "fallback text");
        assertEquals("+8613800000000", textFallback.address);
        assertEquals("fallback text", textFallback.body);
    }

    @Test public void toleratesMalformedPercentAndIgnoresNonSmsSchemes() {
        SmsUriParser.Parsed malformed = SmsUriParser.parse(
                "smsto:+123%ZZ?body=50%ZZoff", null, null);
        assertEquals("+123%ZZ", malformed.address);
        assertEquals("50%ZZoff", malformed.body);

        SmsUriParser.Parsed http = SmsUriParser.parse(
                "https://example.com/?body=ignored", null, null);
        assertNull(http.address);
        assertNull(http.body);
    }
}

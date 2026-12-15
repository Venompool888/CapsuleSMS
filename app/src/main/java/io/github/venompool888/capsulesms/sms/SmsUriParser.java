package io.github.venompool888.capsulesms.sms;

import android.content.Intent;
import android.net.Uri;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

/**
 * Parses sms:/smsto:/mms:/mmsto: URIs cleanly, separating query parameters such as
 * {@code ?body=...} from the recipient address without corrupting {@code +} phone prefixes.
 */
public final class SmsUriParser {
    private SmsUriParser() {}

    public static final class Parsed {
        public final String address;
        public final String body;

        public Parsed(String address, String body) {
            this.address = address;
            this.body = body;
        }
    }

    public static Parsed fromIntent(Intent intent) {
        if (intent == null) return new Parsed(null, null);
        Uri data = intent.getData();
        String rawUri = data == null ? null : data.toString();
        String smsBodyExtra = intent.getStringExtra("sms_body");
        String textExtra = intent.getStringExtra(Intent.EXTRA_TEXT);
        return parse(rawUri, smsBodyExtra, textExtra);
    }

    public static Parsed parse(String rawUri, String extraSmsBody, String extraText) {
        String address = null;
        String queryBody = null;
        if (rawUri != null && !rawUri.isBlank()) {
            String trimmed = rawUri.trim();
            int colon = trimmed.indexOf(':');
            if (colon > 0) {
                String scheme = trimmed.substring(0, colon).toLowerCase(java.util.Locale.ROOT);
                if ("sms".equals(scheme) || "smsto".equals(scheme)
                        || "mms".equals(scheme) || "mmsto".equals(scheme)) {
                    String ssp = trimmed.substring(colon + 1);
                    String query = null;
                    int qIdx = ssp.indexOf('?');
                    if (qIdx >= 0) {
                        query = ssp.substring(qIdx + 1);
                        ssp = ssp.substring(0, qIdx);
                    }
                    int hashIdx = ssp.indexOf('#');
                    if (hashIdx >= 0) {
                        ssp = ssp.substring(0, hashIdx);
                    }
                    while (ssp.startsWith("//")) {
                        ssp = ssp.substring(2);
                    }
                    String decodedAddress = percentDecode(ssp, false).trim();
                    if (!decodedAddress.isEmpty()) {
                        address = decodedAddress;
                    }
                    if (query != null && !query.isEmpty()) {
                        int fragIdx = query.indexOf('#');
                        if (fragIdx >= 0) query = query.substring(0, fragIdx);
                        queryBody = extractQueryParam(query, "body");
                    }
                }
            }
        }
        String body = firstNonBlank(queryBody, extraSmsBody, extraText);
        return new Parsed(address, body);
    }

    private static String extractQueryParam(String query, String targetName) {
        for (String pair : query.split("&")) {
            if (pair.isEmpty()) continue;
            int eq = pair.indexOf('=');
            String rawKey = eq >= 0 ? pair.substring(0, eq) : pair;
            String rawVal = eq >= 0 ? pair.substring(eq + 1) : "";
            String key = percentDecode(rawKey, true).trim();
            if (targetName.equalsIgnoreCase(key)) {
                return percentDecode(rawVal, true);
            }
        }
        return null;
    }

    private static String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) return value;
        }
        return null;
    }

    /**
     * Decodes percent-encoded UTF-8 sequences without throwing on malformed {@code %}.
     * When {@code plusAsSpace} is false (phone numbers), literal {@code +} is preserved.
     */
    static String percentDecode(String input, boolean plusAsSpace) {
        if (input == null || input.isEmpty()) return "";
        ByteArrayOutputStream out = new ByteArrayOutputStream(input.length());
        int len = input.length();
        for (int i = 0; i < len; i++) {
            char c = input.charAt(i);
            if (c == '+' && plusAsSpace) {
                out.write(' ');
            } else if (c == '%' && i + 2 < len) {
                int hi = Character.digit(input.charAt(i + 1), 16);
                int lo = Character.digit(input.charAt(i + 2), 16);
                if (hi >= 0 && lo >= 0) {
                    out.write((hi << 4) | lo);
                    i += 2;
                } else {
                    out.write('%');
                }
            } else if (c < 0x80) {
                out.write(c);
            } else {
                byte[] utf8 = String.valueOf(c).getBytes(StandardCharsets.UTF_8);
                out.write(utf8, 0, utf8.length);
            }
        }
        return out.toString(StandardCharsets.UTF_8);
    }
}

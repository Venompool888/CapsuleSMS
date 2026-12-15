package io.github.venompool888.capsulesms.sync;

import android.content.Context;
import android.security.NetworkSecurityPolicy;

import io.github.venompool888.capsulesms.BuildConfig;
import io.github.venompool888.capsulesms.R;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.function.Predicate;

final class CloudSyncApi {
    private static final int MAX_ENVELOPE_BYTES = 64 * 1024;
    static final int MAX_RESPONSE_BYTES = 2 * 1024 * 1024;

    static String userAgent() {
        String version = BuildConfig.VERSION_NAME;
        return "CapsuleSMS-Android/" + (version == null || version.isBlank() ? "0.3.0" : version);
    }

    static String normalizeServer(String raw) {
        return normalizeServer((Context) null, raw);
    }

    static String normalizeServer(Context context, String raw) {
        String value = raw == null ? "" : raw.trim();
        while (value.endsWith("/")) value = value.substring(0, value.length() - 1);
        try {
            URI uri = URI.create(value);
            if (!("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))
                    || uri.getHost() == null || uri.getRawUserInfo() != null
                    || uri.getRawQuery() != null || uri.getRawFragment() != null) {
                throw new IllegalArgumentException();
            }
            if ("http".equalsIgnoreCase(uri.getScheme()) && !isPrivateHost(uri.getHost())) {
                throw new InsecureServerException();
            }
            return value;
        } catch (InsecureServerException error) {
            // Checked before connecting: the server's own 426 would come after the code was sent.
            throw new IllegalArgumentException(str(
                    context, R.string.cloud_error_http_public_rejected,
                    "Unencrypted HTTP is only allowed on local or private networks (e.g. Tailscale IP). Use HTTPS for public servers."));
        } catch (RuntimeException error) {
            throw new IllegalArgumentException(str(
                    context, R.string.cloud_error_invalid_server_url,
                    "Server URL must be a complete HTTP(S) address"));
        }
    }

    /**
     * Validates a server URL against both private-host rules and the active cleartext policy
     * (derived from network_security_config.xml in runtime builds).
     */
    static String normalizeServer(String raw, Predicate<String> cleartextHostPolicy) {
        return normalizeServer(null, raw, cleartextHostPolicy);
    }

    static String normalizeServer(
            Context context, String raw, Predicate<String> cleartextHostPolicy) {
        String normalized = normalizeServer(context, raw);
        URI uri = URI.create(normalized);
        if ("http".equalsIgnoreCase(uri.getScheme())) {
            String host = uri.getHost();
            if (cleartextHostPolicy == null || host == null || !cleartextHostPolicy.test(host)) {
                throw new IllegalArgumentException(str(
                        context, R.string.cloud_error_cleartext_disallowed,
                        "This build only permits HTTPS connections (debug builds allow local 127.0.0.1/localhost). Please use HTTPS."));
            }
        }
        return normalized;
    }

    static String normalizeServerForRuntime(Context context, String raw) {
        return normalizeServer(context, raw, CloudSyncApi::isCleartextPermittedByPlatform);
    }

    private static boolean isCleartextPermittedByPlatform(String host) {
        if (host == null || host.isBlank()) return false;
        String bareHost = host;
        if (bareHost.startsWith("[") && bareHost.endsWith("]")) {
            bareHost = bareHost.substring(1, bareHost.length() - 1);
        }
        try {
            NetworkSecurityPolicy policy = NetworkSecurityPolicy.getInstance();
            return policy != null && policy.isCleartextTrafficPermitted(bareHost);
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    private static final class InsecureServerException extends RuntimeException {}

    /** Loopback, LAN, link-local, Tailscale/CGNAT and local-only names. Parsed only, never resolved. */
    static boolean isPrivateHost(String rawHost) {
        String host = rawHost.toLowerCase(java.util.Locale.ROOT);
        if (host.startsWith("[") && host.endsWith("]")) {
            String v6 = host.substring(1, host.length() - 1);
            return v6.equals("::1") || v6.startsWith("fc") || v6.startsWith("fd")
                    || v6.startsWith("fe8") || v6.startsWith("fe9")
                    || v6.startsWith("fea") || v6.startsWith("feb");
        }
        int[] v4 = parseIpv4(host);
        if (v4 != null) {
            return v4[0] == 127 || v4[0] == 10
                    || (v4[0] == 172 && v4[1] >= 16 && v4[1] <= 31)
                    || (v4[0] == 192 && v4[1] == 168)
                    || (v4[0] == 100 && v4[1] >= 64 && v4[1] <= 127)
                    || (v4[0] == 169 && v4[1] == 254);
        }
        if (host.endsWith(".")) host = host.substring(0, host.length() - 1);
        return host.equals("localhost") || !host.contains(".")
                || host.endsWith(".localhost") || host.endsWith(".local") || host.endsWith(".lan")
                || host.endsWith(".internal") || host.endsWith(".home.arpa") || host.endsWith(".ts.net");
    }

    private static int[] parseIpv4(String host) {
        String[] parts = host.split("\\.", -1);
        if (parts.length != 4) return null;
        int[] octets = new int[4];
        for (int i = 0; i < 4; i++) {
            if (parts[i].isEmpty() || parts[i].length() > 3 || !parts[i].chars().allMatch(Character::isDigit)) return null;
            octets[i] = Integer.parseInt(parts[i]);
            if (octets[i] > 255) return null;
        }
        return octets;
    }

    static JSONObject connect(Context context, String server, JSONObject body) throws Exception {
        return request(context, server, "", "POST", "/api/v1/connect", body);
    }

    static JSONObject get(CloudSyncConfig config, String path) throws Exception {
        return request(config.context(), config.server(), config.token(), "GET", path, null);
    }

    static JSONObject post(CloudSyncConfig config, String path, JSONObject body) throws Exception {
        return request(config.context(), config.server(), config.token(), "POST", path, body);
    }

    static JSONObject postMessage(CloudSyncConfig config, JSONObject body) throws Exception {
        checkEnvelopeSize(config.context(), body.getJSONObject("envelope").toString());
        try {
            return post(config, "/api/v1/messages", body);
        } catch (ApiException error) {
            if (!error.isInvalidEnvelope()) throw error;
            throw new RejectedEnvelopeException(str(
                    config.context(), R.string.cloud_error_envelope_rejected,
                    "Server rejected encrypted envelope (empty or exceeds 64 KiB)"), error);
        }
    }

    static void checkEnvelopeSize(String serializedEnvelope) throws RejectedEnvelopeException {
        checkEnvelopeSize(null, serializedEnvelope);
    }

    static void checkEnvelopeSize(Context context, String serializedEnvelope)
            throws RejectedEnvelopeException {
        // The server measures its reserialized JSON, where Base64 slashes are not escaped.
        int bytes = serializedEnvelope.replace("\\/", "/").getBytes(StandardCharsets.UTF_8).length;
        if (bytes > MAX_ENVELOPE_BYTES) {
            throw new RejectedEnvelopeException(str(
                    context, R.string.cloud_error_envelope_too_large,
                    "Encrypted envelope exceeds 64 KiB (%1$d bytes)", bytes), null);
        }
    }

    static JSONObject put(CloudSyncConfig config, String path, JSONObject body) throws Exception {
        return request(config.context(), config.server(), config.token(), "PUT", path, body);
    }

    static boolean waitForMessages(CloudSyncConfig config, int timeoutSeconds) throws Exception {
        JSONObject response = request(
                config.context(), config.server(), config.token(), "GET",
                "/api/v1/messages/wait?timeout=" + timeoutSeconds, null,
                (timeoutSeconds + 10) * 1_000);
        return response.optBoolean("available", false);
    }

    private static JSONObject request(
            Context context, String server, String token, String method, String path, JSONObject body)
            throws Exception {
        return request(context, server, token, method, path, body, 20_000);
    }

    private static JSONObject request(
            Context context, String server, String token, String method, String path, JSONObject body,
            int readTimeoutMs) throws Exception {
        String validatedServer = normalizeServerForRuntime(context, server);
        HttpURLConnection connection = (HttpURLConnection) new URL(validatedServer + path).openConnection();
        try {
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(15_000);
            connection.setReadTimeout(readTimeoutMs);
            connection.setRequestMethod(method);
            connection.setRequestProperty("Accept", "application/json");
            connection.setRequestProperty("User-Agent", userAgent());
            if (token != null && !token.isBlank()) {
                connection.setRequestProperty("Authorization", "Bearer " + token);
            }
            if (body != null) {
                connection.setDoOutput(true);
                connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                byte[] encoded = body.toString().getBytes(StandardCharsets.UTF_8);
                connection.setFixedLengthStreamingMode(encoded.length);
                try (OutputStream output = connection.getOutputStream()) {
                    output.write(encoded);
                }
            }
            int status = connection.getResponseCode();
            if (status >= 300 && status < 400) {
                throw new ApiException(status, "redirect_rejected", str(
                        context, R.string.cloud_error_redirect_rejected,
                        "Server returned a redirect (%1$d), rejected for security", status));
            }
            InputStream stream = status >= 400 ? connection.getErrorStream() : connection.getInputStream();
            String response = readBounded(context, stream, MAX_RESPONSE_BYTES);
            boolean ok = status >= 200 && status < 300;
            JSONObject json;
            try {
                json = response.isBlank() ? new JSONObject() : new JSONObject(response);
            } catch (JSONException notJson) {
                // An error page (proxy, or an older server's HTML 404) still has a usable status.
                if (ok) throw notJson;
                json = new JSONObject();
            }
            if (!ok) {
                String fallbackMessage = str(
                        context, R.string.cloud_error_http_status,
                        "Server returned %1$d", status);
                String message = json.optString("message", fallbackMessage);
                throw new ApiException(status, json.optString("error"), message);
            }
            return json;
        } finally {
            connection.disconnect();
        }
    }

    static String readBounded(InputStream stream, int maxBytes) throws IOException {
        return readBounded(null, stream, maxBytes);
    }

    static String readBounded(Context context, InputStream stream, int maxBytes) throws IOException {
        if (stream == null) return "";
        try (InputStream in = stream; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int total = 0;
            int read;
            while ((read = in.read(buffer)) != -1) {
                total += read;
                if (total > maxBytes) {
                    throw new IOException(str(
                            context, R.string.cloud_error_response_too_large,
                            "Server response too large (exceeds %1$d bytes)", maxBytes));
                }
                out.write(buffer, 0, read);
            }
            return out.toString(StandardCharsets.UTF_8);
        }
    }

    private static String str(Context context, int resId, String fallback, Object... args) {
        if (context != null) {
            return args.length == 0 ? context.getString(resId) : context.getString(resId, args);
        }
        return args.length == 0 ? fallback : String.format(java.util.Locale.ROOT, fallback, args);
    }

    static final class ApiException extends Exception {
        final int status;
        private final String code;

        ApiException(int status, String code, String message) {
            super(message);
            this.status = status;
            this.code = code == null ? "" : code;
        }

        String errorCode() {
            return code;
        }

        boolean isInvalidEnvelope() {
            return status == 413 && "invalid_envelope".equals(code);
        }

        boolean isAuthRevoked() {
            return status == 401 || (status == 403 && !"target_not_authorized".equals(code));
        }
    }

    static final class RejectedEnvelopeException extends Exception {
        RejectedEnvelopeException(String message, ApiException cause) {
            super(message, cause);
        }
    }

    private CloudSyncApi() {}
}

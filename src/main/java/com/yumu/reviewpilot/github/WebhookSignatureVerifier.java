package com.yumu.reviewpilot.github;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Verifies GitHub webhook signatures: HMAC-SHA256 of the raw request body
 * with the configured secret, sent as {@code X-Hub-Signature-256: sha256=...}.
 * Comparison is constant-time.
 */
public final class WebhookSignatureVerifier {

    private WebhookSignatureVerifier() {
    }

    public static boolean verify(String secret, byte[] body, String signatureHeader) {
        if (secret == null || secret.isBlank() || body == null
                || signatureHeader == null || !signatureHeader.startsWith("sha256=")) {
            return false;
        }
        String expected = "sha256=" + hmacSha256Hex(secret, body);
        return MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                signatureHeader.strip().getBytes(StandardCharsets.UTF_8));
    }

    static String hmacSha256Hex(String secret, byte[] body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(body));
        } catch (Exception ex) {
            throw new IllegalStateException("HMAC-SHA256 is not available", ex);
        }
    }
}

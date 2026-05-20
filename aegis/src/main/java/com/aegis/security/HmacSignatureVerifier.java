package com.aegis.security;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/**
 * FIX H-01: HMAC-SHA256 webhook signature verification.
 *
 * Replaces the plain X-API-KEY static string check.
 * GitHub-style: sender computes sha256=HMAC(secret, body) and puts it in
 * the X-Hub-Signature-256 header. We recompute and compare.
 *
 * Why better than API key:
 *  - Verifies the payload wasn't tampered with (integrity)
 *  - Verifies it came from a trusted source (authenticity)
 *  - Uses timing-safe comparison (prevents timing attacks)
 *  - Secret never travels in the request
 *
 * Fallback: if HMAC header is absent, falls back to X-API-KEY check
 * for backward compatibility with existing CI pipelines.
 */
@Component
public class HmacSignatureVerifier {

    private static final Logger log = LoggerFactory.getLogger(HmacSignatureVerifier.class);
    private static final String HMAC_ALGORITHM = "HmacSHA256";

    @Value("${app.webhook.secret:}")
    private String webhookSecret;

    @Value("${app.api-key:dev-secret-key-change-me}")
    private String fallbackApiKey;

    /**
     * Verifies the incoming request against HMAC-SHA256 signature.
     * Falls back to plain API key if no HMAC header present.
     *
     * @param rawBody   Raw request body bytes (before JSON parsing)
     * @param signature Value of X-Hub-Signature-256 header (format: "sha256=abc123")
     * @param apiKey    Value of X-API-KEY header (fallback)
     * @return true if authentication passes
     */
    public boolean verify(byte[] rawBody, String signature, String apiKey) {

        // Primary: HMAC-SHA256 verification
        if (signature != null && !signature.isBlank() && !webhookSecret.isBlank()) {
            return verifyHmac(rawBody, signature);
        }

        // Fallback: plain API key (backward compat — log a warning)
        if (apiKey != null && !apiKey.isBlank()) {
            log.warn("SECURITY: Request authenticated via plain API key. " +
                     "Upgrade CI pipeline to use X-Hub-Signature-256 HMAC signing.");
            return MessageDigest.isEqual(
                fallbackApiKey.getBytes(StandardCharsets.UTF_8),
                apiKey.getBytes(StandardCharsets.UTF_8)
            );
        }

        log.warn("SECURITY: Request has neither HMAC signature nor API key.");
        return false;
    }

    private boolean verifyHmac(byte[] body, String signature) {
        try {
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            mac.init(new SecretKeySpec(
                webhookSecret.getBytes(StandardCharsets.UTF_8),
                HMAC_ALGORITHM
            ));
            byte[] computed = mac.doFinal(body);
            String computedHex = "sha256=" + bytesToHex(computed);

            // Timing-safe comparison — prevents timing side-channel attacks
            boolean valid = MessageDigest.isEqual(
                computedHex.getBytes(StandardCharsets.UTF_8),
                signature.getBytes(StandardCharsets.UTF_8)
            );

            if (!valid) {
                log.warn("SECURITY: HMAC signature mismatch — possible tampering or wrong secret.");
            }
            return valid;

        } catch (Exception e) {
            log.error("SECURITY: HMAC verification failed with exception: {}", e.getMessage());
            return false;
        }
    }

    private static String bytesToHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder();
        for (byte b : bytes) sb.append(String.format("%02x", b));
        return sb.toString();
    }
}

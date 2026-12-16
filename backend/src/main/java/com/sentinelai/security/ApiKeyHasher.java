package com.sentinelai.security;

import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * Computes SHA-256 hashes for raw API keys.
 *
 * <p>Only the 64-character lowercase hexadecimal digest is persisted or queried;
 * plaintext API keys are never stored or logged (see AGENTS.md, section 1).</p>
 */
@Component
public class ApiKeyHasher {

    /**
     * Returns the SHA-256 digest of the given raw API key encoded as 64 lowercase
     * hexadecimal characters.
     *
     * @param rawApiKey plaintext API key, must not be null or blank
     * @return 64-character lowercase hexadecimal SHA-256 hash
     * @throws IllegalArgumentException if {@code rawApiKey} is null or blank
     */
    public String sha256Hex(String rawApiKey) {
        if (rawApiKey == null || rawApiKey.isBlank()) {
            throw new IllegalArgumentException("rawApiKey must not be null or blank");
        }
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(rawApiKey.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            // SHA-256 is mandated by the Java platform and must always be available.
            throw new IllegalStateException("SHA-256 algorithm is not available", e);
        }
    }
}

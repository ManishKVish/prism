package com.prism.gateway.security;

import com.prism.gateway.config.PrismSettings;
import com.prism.gateway.domain.AppUserEntity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Issues and checks HS256 JSON Web Tokens. The format is the standard three
 * base64url segments {@code header.payload.signature}. Nothing is encrypted:
 * the payload only carries the username, the role and the display name.
 */
@Component
public class JwtService {

    private static final Logger log = LoggerFactory.getLogger(JwtService.class);
    private static final String ISSUER = "prism-gateway";
    private static final String HEADER_JSON = "{\"alg\":\"HS256\",\"typ\":\"JWT\"}";
    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder DECODER = Base64.getUrlDecoder();

    /** The signed facts of a token, after the signature and the expiry check. */
    public record Claims(String username, String role, String displayName, long expiresAt) {
        public boolean isAdmin() {
            return "ADMIN".equalsIgnoreCase(role);
        }
    }

    private final SecretKeySpec key;
    private final long ttlSeconds;
    private final ObjectMapper mapper;

    public JwtService(PrismSettings settings, ObjectMapper mapper) {
        String secret = settings.jwtSecret();
        if (secret == null || secret.isBlank()) {
            // No secret in the repository, so nothing public can sign a token.
            // The cost is that a restart invalidates every issued token.
            byte[] random = new byte[32];
            new SecureRandom().nextBytes(random);
            secret = Base64.getEncoder().encodeToString(random);
            log.warn("prism.jwt-secret is not set. This run uses a random secret, so every "
                    + "token stops working when the gateway restarts. Set PRISM_JWT_SECRET.");
        } else if (secret.length() < 32) {
            throw new IllegalStateException(
                    "prism.jwt-secret must be at least 32 characters. Set PRISM_JWT_SECRET.");
        }
        this.key = new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
        this.ttlSeconds = Math.max(60L, settings.jwtTtlMinutes() * 60L);
        this.mapper = mapper;
        log.info("JWT auth enabled, tokens live {} minutes", ttlSeconds / 60);
    }

    public String issue(AppUserEntity user) {
        long now = Instant.now().getEpochSecond();
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("iss", ISSUER);
        payload.put("sub", user.getUsername());
        payload.put("role", user.getRole().toUpperCase());
        payload.put("name", user.getDisplayName());
        payload.put("iat", now);
        payload.put("exp", now + ttlSeconds);
        String body = encodeText(HEADER_JSON) + "." + encodeText(write(payload));
        return body + "." + ENCODER.encodeToString(sign(body));
    }

    public long ttlSeconds() {
        return ttlSeconds;
    }

    public Optional<Claims> verify(String token) {
        if (token == null || token.isBlank()) {
            return Optional.empty();
        }
        String[] parts = token.trim().split("\\.");
        if (parts.length != 3) {
            return Optional.empty();
        }
        try {
            String body = parts[0] + "." + parts[1];
            if (!MessageDigest.isEqual(sign(body), DECODER.decode(parts[2]))) {
                return Optional.empty();
            }
            Map<String, Object> payload = readPayload(parts[1]);
            long exp = asLong(payload.get("exp"));
            if (exp <= Instant.now().getEpochSecond()) {
                return Optional.empty();
            }
            String username = string(payload.get("sub"));
            String role = string(payload.get("role"));
            if (username == null || username.isBlank() || role == null) {
                return Optional.empty();
            }
            return Optional.of(new Claims(username, role, string(payload.get("name")), exp));
        } catch (RuntimeException e) {
            return Optional.empty();
        }
    }

    private byte[] sign(String body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(key);
            return mac.doFinal(body.getBytes(StandardCharsets.US_ASCII));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HmacSHA256 is not available in this JVM", e);
        }
    }

    /** Encodes already-serialized JSON; serializing it again would add quotes. */
    private String encodeText(String json) {
        return ENCODER.encodeToString(json.getBytes(StandardCharsets.UTF_8));
    }

    private String write(Object value) {
        try {
            return mapper.writeValueAsString(value);
        } catch (RuntimeException e) {
            throw new IllegalStateException("Could not write a JWT payload", e);
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> readPayload(String segment) {
        Object parsed = mapper.readValue(new String(DECODER.decode(segment), StandardCharsets.UTF_8), Map.class);
        return parsed instanceof Map<?, ?> map ? (Map<String, Object>) map : Map.of();
    }

    private static String string(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private static long asLong(Object value) {
        return value instanceof Number number ? number.longValue() : 0L;
    }
}

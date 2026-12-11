package com.prism.gateway.api;

import com.prism.gateway.domain.AppUserEntity;
import com.prism.gateway.domain.AppUserRepository;
import com.prism.gateway.domain.VirtualKeyEntity;
import com.prism.gateway.domain.VirtualKeyRepository;
import com.prism.gateway.security.JwtService;
import com.prism.gateway.security.LoginRateLimiter;
import com.prism.gateway.security.PasswordHasher;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Sign-in for the console ({@code ADMIN}) and the chat client ({@code USER}).
 * A correct username and password return a JWT. The user's virtual key is
 * resolved on the server, so the client never stores a key.
 */
@RestController
@RequestMapping("/auth")
public class AuthController {

    public record LoginRequest(String username, String password) {
    }

    private final AppUserRepository users;
    private final VirtualKeyRepository keys;
    private final JwtService jwt;
    private final LoginRateLimiter loginAttempts;

    public AuthController(AppUserRepository users, VirtualKeyRepository keys, JwtService jwt,
                          LoginRateLimiter loginAttempts) {
        this.users = users;
        this.keys = keys;
        this.jwt = jwt;
        this.loginAttempts = loginAttempts;
    }

    @PostMapping("/login")
    public ResponseEntity<?> login(@RequestBody(required = false) LoginRequest request,
                                   HttpServletRequest http) {
        if (request == null || blank(request.username()) || blank(request.password())) {
            return error(HttpStatus.BAD_REQUEST, "Provide 'username' and 'password'", "invalid_request_error");
        }
        String attemptKey = request.username().trim() + "|" + http.getRemoteAddr();
        if (!loginAttempts.allow(attemptKey)) {
            long retryAfter = loginAttempts.retryAfterSeconds(attemptKey);
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                    .header("Retry-After", String.valueOf(retryAfter))
                    .body(ApiModels.ErrorEnvelope.of(
                            "Too many failed sign-ins. Wait " + retryAfter + " seconds.",
                            "rate_limit_exceeded"));
        }
        Optional<AppUserEntity> found = users.findById(request.username().trim());
        if (found.isEmpty() || !PasswordHasher.matches(request.password(), found.get().getPasswordHash())) {
            loginAttempts.recordFailure(attemptKey);
            return error(HttpStatus.UNAUTHORIZED, "Invalid username or password", "authentication_error");
        }
        loginAttempts.reset(attemptKey);
        AppUserEntity user = found.get();
        String token = jwt.issue(user);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("token", token);
        body.put("token_type", "Bearer");
        body.put("expires_in", jwt.ttlSeconds());
        body.put("expires_at", Instant.now().plusSeconds(jwt.ttlSeconds()).toString());
        body.put("user", view(user));
        return ResponseEntity.ok(body);
    }

    @GetMapping("/me")
    public ResponseEntity<?> me(@RequestHeader(value = "Authorization", required = false) String authorization) {
        String token = bearer(authorization);
        Optional<JwtService.Claims> claims = jwt.verify(token);
        if (claims.isEmpty()) {
            return error(HttpStatus.UNAUTHORIZED, "Send a valid Bearer token", "authentication_error");
        }
        Optional<AppUserEntity> user = users.findById(claims.get().username());
        if (user.isEmpty()) {
            return error(HttpStatus.UNAUTHORIZED, "The user in this token no longer exists", "authentication_error");
        }
        return ResponseEntity.ok(view(user.get()));
    }

    private Map<String, Object> view(AppUserEntity user) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("username", user.getUsername());
        out.put("display_name", user.getDisplayName());
        out.put("role", user.getRole().toUpperCase());
        out.put("virtual_key", user.getVirtualKey());
        out.put("models", models(user.getVirtualKey()));
        return out;
    }

    private List<String> models(String virtualKey) {
        if (virtualKey == null) {
            return List.of();
        }
        Optional<VirtualKeyEntity> key = keys.findByVirtualKeyAndStatus(virtualKey, "active");
        if (key.isEmpty()) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        for (String allowed : key.get().getModelAllowlist().split(",")) {
            if (!allowed.isBlank()) {
                out.add(allowed.trim());
            }
        }
        return out;
    }

    private ResponseEntity<ApiModels.ErrorEnvelope> error(HttpStatus status, String message, String type) {
        return ResponseEntity.status(status).body(ApiModels.ErrorEnvelope.of(message, type));
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }

    private static String bearer(String header) {
        if (header == null) {
            return null;
        }
        String trimmed = header.trim();
        if (!trimmed.regionMatches(true, 0, "Bearer ", 0, 7)) {
            return null;
        }
        String value = trimmed.substring(7).trim();
        return value.isEmpty() ? null : value;
    }
}

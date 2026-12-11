package com.prism.gateway.api;

import com.prism.gateway.config.PrismSettings;
import com.prism.gateway.security.JwtService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

import java.io.IOException;
import java.util.Optional;

/**
 * Guards the admin plane. A request passes with a valid JWT whose role is
 * {@code ADMIN}, or with the static service token used by scripts and drills.
 * A signed-in {@code USER} gets 403, which keeps the dashboard admin-only.
 */
@Component
public class AdminSecurityInterceptor implements HandlerInterceptor {

    private final PrismSettings settings;
    private final JwtService jwt;

    public AdminSecurityInterceptor(PrismSettings settings, JwtService jwt) {
        this.settings = settings;
        this.jwt = jwt;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
            throws IOException {
        if ("OPTIONS".equalsIgnoreCase(request.getMethod())) {
            return true; // CORS preflight carries no credentials
        }
        String authorization = request.getHeader("Authorization");
        String token = bearer(authorization);
        if (token != null) {
            Optional<JwtService.Claims> claims = jwt.verify(token);
            if (claims.isPresent()) {
                if (claims.get().isAdmin()) {
                    return true;
                }
                write(response, 403, "Admin role required", "forbidden");
                return false;
            }
            write(response, 401, "Invalid or expired token", "authentication_error");
            return false;
        }

        String expected = settings.adminToken();
        boolean serviceTokenConfigured = expected != null && !expected.isBlank();
        if (serviceTokenConfigured && expected.equals(request.getHeader("x-admin-token"))) {
            return true;
        }
        write(response, 401, serviceTokenConfigured
                ? "Sign in as an admin, or send x-admin-token"
                : "Sign in as an admin (the service token is not configured)", "authentication_error");
        return false;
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

    private void write(HttpServletResponse response, int status, String message, String type) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json");
        response.getWriter().write("{\"error\":{\"message\":\"" + message + "\",\"type\":\"" + type
                + "\",\"code\":\"" + type + "\"}}");
    }
}

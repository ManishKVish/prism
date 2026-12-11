package com.prism.gateway.api;

import com.prism.gateway.config.PrismSettings;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

/** Demo admin gate: a static token in a header. Replace with real auth in production. */
@Component
public class AdminAuthInterceptor implements HandlerInterceptor {

    private final PrismSettings settings;

    public AdminAuthInterceptor(PrismSettings settings) {
        this.settings = settings;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
            throws java.io.IOException {
        if ("OPTIONS".equalsIgnoreCase(request.getMethod())) {
            return true; // CORS preflight carries no custom headers
        }
        String expected = settings.adminToken();
        if (expected == null || expected.isBlank()) {
            return true;
        }
        String provided = request.getHeader("x-admin-token");
        if (provided == null) {
            String authorization = request.getHeader("Authorization");
            if (authorization != null && authorization.regionMatches(true, 0, "Bearer ", 0, 7)) {
                provided = authorization.substring(7).trim();
            }
        }
        if (expected.equals(provided)) {
            return true;
        }
        response.setStatus(401);
        response.setContentType("application/json");
        response.getWriter().write("{\"error\":{\"message\":\"Admin token required\","
                + "\"type\":\"authentication_error\",\"code\":\"authentication_error\"}}");
        return false;
    }
}

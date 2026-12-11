package com.prism.gateway.api;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Liveness probe for load balancers and the quick start. It needs no token, so
 * it must not report anything private: no keys, no settings, no provider states.
 */
@RestController
public class HealthController {

    private final Instant startedAt = Instant.now();

    @GetMapping({"/health", "/healthz"})
    public Map<String, Object> health() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", "ok");
        body.put("service", "prism-gateway");
        body.put("uptime_seconds", Duration.between(startedAt, Instant.now()).toSeconds());
        return body;
    }
}

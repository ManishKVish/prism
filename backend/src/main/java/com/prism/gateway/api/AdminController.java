package com.prism.gateway.api;

import com.prism.gateway.config.GatewayConfig;
import com.prism.gateway.core.BudgetService;
import com.prism.gateway.core.ProviderHealth;
import com.prism.gateway.core.RoutingEvalService;
import com.prism.gateway.domain.RequestLogEntity;
import com.prism.gateway.domain.RequestLogRepository;
import com.prism.gateway.domain.UsageRecordEntity;
import com.prism.gateway.domain.UsageRecordRepository;
import com.prism.gateway.domain.VirtualKeyEntity;
import com.prism.gateway.domain.VirtualKeyRepository;
import org.springframework.data.domain.Limit;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Admin plane: usage, logs, cache stats, provider health, routing eval. */
@RestController
@RequestMapping("/admin")
public class AdminController {

    private final VirtualKeyRepository keys;
    private final UsageRecordRepository usage;
    private final RequestLogRepository logs;
    private final ProviderHealth providerHealth;
    private final RoutingEvalService routingEval;
    private final GatewayConfig config;
    private final ObjectMapper mapper;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();

    public AdminController(VirtualKeyRepository keys, UsageRecordRepository usage, RequestLogRepository logs,
                           ProviderHealth providerHealth, RoutingEvalService routingEval,
                           GatewayConfig config, ObjectMapper mapper) {
        this.keys = keys;
        this.usage = usage;
        this.logs = logs;
        this.providerHealth = providerHealth;
        this.routingEval = routingEval;
        this.config = config;
        this.mapper = mapper;
    }

    @GetMapping("/usage")
    public Map<String, Object> usage(@RequestParam(required = false) String key,
                                     @RequestParam(required = false) String from,
                                     @RequestParam(required = false) String to) {
        String fromPeriod = period(from, BudgetService.period());
        String toPeriod = period(to, BudgetService.period());
        List<UsageRecordEntity> rows = usage.findAll().stream()
                .filter(row -> key == null || key.isBlank() || row.getVirtualKey().equals(key))
                .filter(row -> row.getPeriod().compareTo(fromPeriod) >= 0 && row.getPeriod().compareTo(toPeriod) <= 0)
                .toList();

        long requests = 0;
        long promptTokens = 0;
        long completionTokens = 0;
        long cacheHits = 0;
        BigDecimal cost = BigDecimal.ZERO;
        BigDecimal reserved = BigDecimal.ZERO;
        List<Map<String, Object>> byPeriod = new ArrayList<>();
        for (UsageRecordEntity row : rows) {
            requests += row.getRequests();
            promptTokens += row.getPromptTokens();
            completionTokens += row.getCompletionTokens();
            cacheHits += row.getCacheHits();
            cost = cost.add(row.getSpentUsd());
            reserved = reserved.add(row.getReservedUsd());
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("period", row.getPeriod());
            entry.put("requests", row.getRequests());
            entry.put("cost_usd", row.getSpentUsd());
            byPeriod.add(entry);
        }

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("key", key);
        body.put("from", fromPeriod);
        body.put("to", toPeriod);
        body.put("requests", requests);
        body.put("prompt_tokens", promptTokens);
        body.put("completion_tokens", completionTokens);
        body.put("cost_usd", cost);
        body.put("cache_hits", cacheHits);
        body.put("reserved_usd", reserved);
        body.put("by_period", byPeriod);
        return body;
    }

    @GetMapping("/logs")
    public Map<String, Object> logs(@RequestParam(required = false) String key,
                                    @RequestParam(defaultValue = "25") int limit) {
        int bounded = Math.min(Math.max(limit, 1), 200);
        List<RequestLogEntity> rows = (key == null || key.isBlank())
                ? logs.findAllByOrderByCreatedAtDesc(Limit.of(bounded))
                : logs.findByVirtualKeyOrderByCreatedAtDesc(key, Limit.of(bounded));
        List<Map<String, Object>> entries = rows.stream().map(this::asMap).toList();
        return Map.of("count", entries.size(), "entries", entries);
    }

    @GetMapping("/cache/stats")
    public Map<String, Object> cacheStats() {
        Instant since = Instant.now().minus(24, ChronoUnit.HOURS);
        long hits = logs.countHitsSince(since);
        long total = logs.countSince(since);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("window_hours", 24);
        body.put("hits", hits);
        body.put("requests", total);
        body.put("hit_rate", total == 0 ? 0 : Math.round((double) hits / total * 1000) / 1000.0);
        return body;
    }

    @GetMapping("/providers/health")
    public Map<String, Object> providerHealth() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("window_seconds", providerHealth.windowSeconds());
        body.put("error_rate_threshold", providerHealth.errorRateThreshold());
        body.put("p95_latency_ms", providerHealth.p95LatencyMs());
        body.put("min_samples", ProviderHealth.MIN_SAMPLES);
        body.put("providers", providerHealth.snapshot());
        body.put("configured", config.providers().keySet());
        return body;
    }

    @GetMapping("/keys")
    public List<Map<String, Object>> keys() {
        List<Map<String, Object>> out = new ArrayList<>();
        for (VirtualKeyEntity key : keys.findAllByOrderByTeamAsc()) {
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("virtual_key", key.getVirtualKey());
            entry.put("team", key.getTeam());
            entry.put("monthly_budget_usd", key.getMonthlyBudgetUsd());
            entry.put("requests_per_minute", key.getRequestsPerMinute());
            entry.put("tokens_per_minute", key.getTokensPerMinute());
            entry.put("model_allowlist", key.getModelAllowlist());
            entry.put("semantic_cache", Map.of("enabled", key.isCacheEnabled(),
                    "similarity_threshold", key.getCacheThreshold()));
            entry.put("status", key.getStatus());
            out.add(entry);
        }
        return out;
    }

    @GetMapping("/routing/eval")
    public RoutingEvalService.Report routingEval() throws IOException {
        return routingEval.run();
    }

    /** Demo helper: forwards failure injection to a mock provider's /admin/config. */
    @PostMapping("/providers/{name}/inject")
    public Map<String, Object> inject(@PathVariable String name, @RequestBody Map<String, Object> body) {
        GatewayConfig.ProviderConfig provider = config.providers().get(name);
        if (provider == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown provider " + name);
        }
        String base = provider.baseUrl().replaceAll("/v1/?$", "");
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(base + "/admin/config"))
                    .timeout(Duration.ofSeconds(5))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body)))
                    .build();
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            @SuppressWarnings("unchecked")
            Map<String, Object> parsed = (Map<String, Object>) mapper.readValue(response.body(), Map.class);
            return parsed;
        } catch (IOException e) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,
                    "Could not reach provider " + name + ": " + e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Interrupted");
        }
    }

    private Map<String, Object> asMap(RequestLogEntity entry) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("request_id", entry.getRequestId());
        map.put("virtual_key", entry.getVirtualKey());
        map.put("requested_model", entry.getRequestedModel());
        map.put("resolved_provider", entry.getResolvedProvider());
        map.put("resolved_model", entry.getResolvedModel());
        map.put("status", entry.getStatus());
        map.put("prompt_tokens", entry.getPromptTokens());
        map.put("completion_tokens", entry.getCompletionTokens());
        map.put("cost_usd", entry.getCostUsd());
        map.put("cache", entry.getCache());
        map.put("fallback", entry.isFallback());
        map.put("route_reason", entry.getRouteReason());
        map.put("retries", entry.getRetries());
        map.put("latency_ms", entry.getLatencyMs());
        map.put("upstream_latency_ms", entry.getUpstreamLatencyMs());
        map.put("streamed", entry.isStreamed());
        map.put("created_at", entry.getCreatedAt());
        return map;
    }

    private String period(String value, String fallback) {
        if (value == null || value.isBlank()) {
            return fallback;
        }
        return value.length() >= 7 ? value.substring(0, 7) : fallback;
    }
}

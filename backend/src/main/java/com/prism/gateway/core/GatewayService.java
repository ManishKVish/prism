package com.prism.gateway.core;

import com.prism.gateway.api.ApiModels;
import com.prism.gateway.config.GatewayConfig;
import com.prism.gateway.config.PrismSettings;
import com.prism.gateway.domain.CacheEntryEntity;
import com.prism.gateway.domain.RequestLogEntity;
import com.prism.gateway.domain.RequestLogRepository;
import com.prism.gateway.domain.VirtualKeyEntity;
import com.prism.gateway.domain.VirtualKeyRepository;
import com.prism.gateway.provider.CompletionResult;
import com.prism.gateway.provider.ProviderAdapter;
import com.prism.gateway.provider.ProviderRegistry;
import com.prism.gateway.provider.UpstreamCall;
import com.prism.gateway.provider.UpstreamException;
import com.prism.gateway.provider.LineSource;
import com.prism.gateway.security.ApiKeyResolver;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * The request pipeline: authenticate, guard, route, cache, call upstream with
 * retries and failover, then meter and log.
 *
 * <p>Guard order is fixed and documented: auth -> model -> allowlist -> rate
 * limit -> budget -> cache -> upstream.
 */
@Service
public class GatewayService {

    private static final Logger log = LoggerFactory.getLogger(GatewayService.class);

    public record GatewayResponse(int status, Map<String, String> headers, Object body) {
    }

    public record StreamPlan(int status, Map<String, String> headers, Object errorBody,
                             Consumer<OutputStream> writer) {
        public boolean failed() {
            return errorBody != null;
        }
    }

    private final VirtualKeyRepository keys;
    private final RequestLogRepository requestLog;
    private final GatewayConfig config;
    private final AliasRouter router;
    private final RateLimiter rateLimiter;
    private final CostCalculator costs;
    private final BudgetService budget;
    private final SemanticCacheService cache;
    private final ProviderRegistry providers;
    private final ProviderHealth health;
    private final PrismSettings settings;
    private final ApiKeyResolver apiKeys;
    private final ObjectMapper mapper;

    public GatewayService(VirtualKeyRepository keys, RequestLogRepository requestLog, GatewayConfig config,
                          AliasRouter router, RateLimiter rateLimiter, CostCalculator costs, BudgetService budget,
                          SemanticCacheService cache, ProviderRegistry providers, ProviderHealth health,
                          PrismSettings settings, ApiKeyResolver apiKeys, ObjectMapper mapper) {
        this.keys = keys;
        this.requestLog = requestLog;
        this.config = config;
        this.router = router;
        this.rateLimiter = rateLimiter;
        this.costs = costs;
        this.budget = budget;
        this.cache = cache;
        this.providers = providers;
        this.health = health;
        this.settings = settings;
        this.apiKeys = apiKeys;
        this.mapper = mapper;
    }

    // ---------------------------------------------------------------- admission

    private sealed interface Prep permits Admitted, Rejected {
    }

    private record Admitted(VirtualKeyEntity key, String requestedModel, AliasRouter.Resolution resolution,
                            String conversationText, BigDecimal reserved, String requestId,
                            Instant startedAt) implements Prep {
    }

    private record Rejected(int status, ApiModels.ErrorBody error, VirtualKeyEntity key, String requestedModel,
                            String requestId) implements Prep {
    }

    private Prep prepare(ApiModels.ChatRequest request, String authHeader, boolean streaming) {
        Instant startedAt = Instant.now();
        String requestId = "req_" + UUID.randomUUID().toString().replace("-", "").substring(0, 24);
        String model = request.model();

        // A virtual key or a signed-in user's JWT. The JWT maps to the user's key.
        String rawKey = apiKeys.resolve(bearer(authHeader));
        if (rawKey == null) {
            return rejected(401, "Missing or invalid credentials. Send Authorization: Bearer <virtual-key>",
                    "authentication_error", null, model, requestId);
        }
        Optional<VirtualKeyEntity> found = keys.findByVirtualKeyAndStatus(rawKey, "active");
        if (found.isEmpty()) {
            return rejected(401, "Unknown or disabled virtual key", "authentication_error",
                    null, model, requestId);
        }
        VirtualKeyEntity key = found.get();

        if (model == null || model.isBlank()) {
            return rejected(400, "'model' is required", "invalid_request_error", key, model, requestId);
        }
        if (request.messages() == null || request.messages().isEmpty()) {
            return rejected(400, "'messages' must be a non-empty list", "invalid_request_error",
                    key, model, requestId);
        }

        String lastUser = request.messages().stream()
                .filter(message -> "user".equalsIgnoreCase(message.role()))
                .map(ApiModels.Message::text)
                .reduce((first, second) -> second)
                .orElse("");
        if (lastUser.isBlank()) {
            return rejected(400, "'messages' must contain a user message", "invalid_request_error",
                    key, model, requestId);
        }
        String conversation = conversationText(request);

        Optional<AliasRouter.Resolution> resolution = router.resolve(model, lastUser);
        if (resolution.isEmpty()) {
            return rejected(404, "Unknown model or alias '" + model + "'", "not_found_error",
                    key, model, requestId);
        }
        if (!key.allows(model)) {
            return rejected(403, "Model '" + model + "' is not on this key's allowlist", "model_not_allowed",
                    key, model, requestId);
        }

        int promptTokens = costs.estimatePromptTokens(conversation);
        RateLimiter.Decision limit = rateLimiter.tryAcquire(key.getVirtualKey(),
                key.getRequestsPerMinute(), key.getTokensPerMinute(), promptTokens);
        if (!limit.allowed()) {
            ApiModels.ErrorBody body = new ApiModels.ErrorBody(
                    "Rate limit exceeded (" + limit.reason() + ")", "rate_limit_exceeded", "rate_limit_exceeded");
            return new Rejected(429, body, key, model, requestId);
        }

        AliasRouter.Resolution route = resolution.get();
        GatewayConfig.ModelPrice primaryPrice = config.prices().get(route.primary().model());
        BigDecimal reservation = costs.promptOnly(primaryPrice, promptTokens);
        BudgetService.Reservation budgetCheck = budget.reserve(key, reservation);
        if (!budgetCheck.admitted()) {
            return rejected(402, budgetCheck.message(), "budget_exceeded", key, model, requestId);
        }

        log.debug("Admitted {} for {} route={} streaming={}", requestId, key.getTeam(), route.reason(), streaming);
        return new Admitted(key, model, route, conversation, budgetCheck.reserved(), requestId, startedAt);
    }

    private Rejected rejected(int status, String message, String type, VirtualKeyEntity key,
                              String model, String requestId) {
        return new Rejected(status, new ApiModels.ErrorBody(message, type, type), key, model, requestId);
    }

    private String bearer(String header) {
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

    private String conversationText(ApiModels.ChatRequest request) {
        StringBuilder builder = new StringBuilder();
        for (ApiModels.Message message : request.messages()) {
            builder.append(message.role()).append(": ").append(message.text()).append('\n');
        }
        return builder.toString().trim();
    }

    // ------------------------------------------------------------ non-streaming

    public GatewayResponse complete(ApiModels.ChatRequest request, String authHeader) {
        Prep prep = prepare(request, authHeader, false);
        if (prep instanceof Rejected rejected) {
            recordRejection(rejected);
            return new GatewayResponse(rejected.status(), errorHeaders(),
                    new ApiModels.ErrorEnvelope(rejected.error()));
        }
        Admitted admitted = (Admitted) prep;
        try {
            return completeAdmitted(admitted, request);
        } catch (RuntimeException unexpected) {
            // Never leave a reservation behind on an unexpected failure.
            budget.release(admitted.key().getVirtualKey(), admitted.reserved());
            throw unexpected;
        }
    }

    private GatewayResponse completeAdmitted(Admitted admitted, ApiModels.ChatRequest request) {
        VirtualKeyEntity key = admitted.key();
        long started = System.nanoTime();

        // One probe per request: the vector used for the lookup is the one
        // stored on a miss, so an embedding is never computed twice.
        SemanticCacheService.Probe probe = null;
        if (key.isCacheEnabled()) {
            SemanticCacheService.Lookup found = cache.lookup(key.getVirtualKey(),
                    admitted.resolution().tierAlias(), admitted.conversationText(), key.getCacheThreshold());
            if (found.hit().isPresent()) {
                return serveFromCache(admitted, found.hit().get(), started);
            }
            probe = found.probe();
        }

        Attempt attempt = callUpstream(admitted, upstreamBody(request, false));
        if (attempt.failure() != null) {
            budget.release(key.getVirtualKey(), admitted.reserved());
            recordFailure(admitted, attempt, started);
            return new GatewayResponse(502, errorHeaders(),
                    ApiModels.ErrorEnvelope.of(attempt.failure(), "upstream_error"));
        }

        CompletionResult result = attempt.result();
        BigDecimal cost = costs.cost(config.prices().get(attempt.entry().model()),
                result.promptTokens(), result.completionTokens());
        ApiModels.Usage usage = new ApiModels.Usage(result.promptTokens(), result.completionTokens(),
                result.promptTokens() + result.completionTokens());
        ApiModels.ChatCompletion completion = ApiModels.ChatCompletion.of(result.id(),
                Instant.now().getEpochSecond(), attempt.entry().model(), result.content(), usage);

        if (probe != null) {
            try {
                cache.store(key.getVirtualKey(), admitted.resolution().tierAlias(),
                        mapper.writeValueAsString(completion), result.id(), probe);
            } catch (RuntimeException e) {
                log.warn("Cache store failed for {}: {}", admitted.requestId(), e.getMessage());
            }
        }

        budget.settle(key.getVirtualKey(), admitted.reserved(), cost,
                result.promptTokens(), result.completionTokens(), false);
        recordSuccess(admitted, attempt, cost, result.promptTokens(), result.completionTokens(),
                elapsedMs(started), false);

        return new GatewayResponse(200,
                servedHeaders(attempt.entry(), isFallback(admitted, attempt), cost), completion);
    }

    private GatewayResponse serveFromCache(Admitted admitted, SemanticCacheService.Hit hit, long started) {
        CacheEntryEntity entry = hit.entry();
        ApiModels.ChatCompletion completion = parseCompletion(entry.getResponseBody());
        int promptTokens = completion == null || completion.usage() == null
                ? 0 : completion.usage().promptTokens();
        int completionTokens = completion == null || completion.usage() == null
                ? 0 : completion.usage().completionTokens();

        budget.settle(admitted.key().getVirtualKey(), admitted.reserved(), BigDecimal.ZERO,
                promptTokens, completionTokens, true);
        requestLog.save(newLog(admitted, "cache_hit")
                .tokens(promptTokens, completionTokens)
                .cost(BigDecimal.ZERO)
                .cache("hit")
                .fallback(false)
                .retries(0)
                .latency(elapsedMs(started), null)
                .streamed(false));

        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("x-prism-provider", "cache/semantic");
        headers.put("x-prism-cache", "hit");
        headers.put("x-prism-cache-match", hit.match());
        headers.put("x-prism-fallback", "false");
        headers.put("x-prism-cost-usd", "0");
        Object body = completion == null
                ? ApiModels.ErrorEnvelope.of("Cached response is unreadable", "internal_error")
                : completion;
        return new GatewayResponse(200, headers, body);
    }

    // ---------------------------------------------------------------- streaming

    public StreamPlan stream(ApiModels.ChatRequest request, String authHeader) {
        Prep prep = prepare(request, authHeader, true);
        if (prep instanceof Rejected rejected) {
            recordRejection(rejected);
            return new StreamPlan(rejected.status(), errorHeaders(),
                    new ApiModels.ErrorEnvelope(rejected.error()), null);
        }
        Admitted admitted = (Admitted) prep;
        try {
            return openStream(admitted, request);
        } catch (RuntimeException unexpected) {
            budget.release(admitted.key().getVirtualKey(), admitted.reserved());
            throw unexpected;
        }
    }

    private StreamPlan openStream(Admitted admitted, ApiModels.ChatRequest request) {
        Map<String, Object> upstreamBody = upstreamBody(request, true);
        String lastFailure = "No provider available for '" + admitted.requestedModel() + "'";

        List<AliasRouter.ChainEntry> chain = preferHealthy(admitted, admitted.resolution().chain());
        for (AliasRouter.ChainEntry entry : chain) {
            Optional<ProviderAdapter> adapter = providers.adapter(entry.provider());
            if (adapter.isEmpty()) {
                lastFailure = missingProvider(entry.provider());
                continue;
            }
            try {
                LineSource stream = adapter.get().openStream(
                        new UpstreamCall(entry.model(), upstreamBody), timeout());
                Attempt attempt = new Attempt(entry, null, null, 0);
                boolean fallback = isFallback(admitted, attempt);
                if (fallback) {
                    health.recordFallback(entry.provider());
                }
                long started = System.nanoTime();
                return new StreamPlan(200, servedHeaders(entry, fallback, null), null,
                        out -> pump(admitted, attempt, stream, out, started));
            } catch (UpstreamException e) {
                health.recordFailure(entry.provider());
                lastFailure = e.getMessage();
                log.warn("Stream open failed on {}: {}", entry.provider(), e.getMessage());
            }
        }

        budget.release(admitted.key().getVirtualKey(), admitted.reserved());
        requestLog.save(newLog(admitted, "upstream_error")
                .cost(BigDecimal.ZERO)
                .cache("miss")
                .fallback(false)
                .retries(0)
                .latency(elapsedMs(admitted.startedAt()), null)
                .streamed(true));
        return new StreamPlan(502, errorHeaders(),
                ApiModels.ErrorEnvelope.of(lastFailure, "upstream_error"), null);
    }

    private void pump(Admitted admitted, Attempt attempt, LineSource stream, OutputStream out, long started) {
        int promptTokens = 0;
        int completionTokens = 0;
        boolean completed = false;
        try {
            String line;
            while ((line = stream.nextLine()) != null) {
                if (!line.startsWith("data:")) {
                    continue;
                }
                String payload = line.substring(5).trim();
                if ("[DONE]".equals(payload)) {
                    break;
                }
                int[] usage = usageOf(payload);
                if (usage != null) {
                    promptTokens = usage[0];
                    completionTokens = usage[1];
                }
                out.write(("data: " + payload + "\n\n").getBytes(StandardCharsets.UTF_8));
                out.flush();
            }
            out.write("data: [DONE]\n\n".getBytes(StandardCharsets.UTF_8));
            out.flush();
            completed = true;
        } catch (IOException e) {
            log.warn("Stream for {} ended early: {}", admitted.requestId(), e.getMessage());
            writeStreamError(out, "Upstream stream failed: " + e.getMessage());
        } finally {
            stream.close();
            long latencyMs = elapsedMs(started);
            BigDecimal cost = costs.cost(config.prices().get(attempt.entry().model()),
                    promptTokens, completionTokens);
            if (completed) {
                budget.settle(admitted.key().getVirtualKey(), admitted.reserved(), cost,
                        promptTokens, completionTokens, false);
                recordSuccess(admitted, attempt, cost, promptTokens, completionTokens, latencyMs, true);
            } else {
                budget.release(admitted.key().getVirtualKey(), admitted.reserved());
                requestLog.save(newLog(admitted, "upstream_error")
                        .resolved(attempt.entry().provider(), attempt.entry().model())
                        .tokens(promptTokens, completionTokens)
                        .cost(BigDecimal.ZERO)
                        .cache("miss")
                        .fallback(false)
                        .retries(attempt.retries())
                        .latency(latencyMs, null)
                        .streamed(true));
            }
        }
    }

    private void writeStreamError(OutputStream out, String message) {
        try {
            String payload = mapper.writeValueAsString(
                    ApiModels.ErrorEnvelope.of(message, "upstream_error"));
            out.write(("data: " + payload + "\n\n").getBytes(StandardCharsets.UTF_8));
            out.write("data: [DONE]\n\n".getBytes(StandardCharsets.UTF_8));
            out.flush();
        } catch (IOException | RuntimeException ignored) {
            // the client is already gone
        }
    }

    /** Extracts [prompt, completion] tokens from an SSE chunk carrying usage, else null. */
    @SuppressWarnings("unchecked")
    private int[] usageOf(String payload) {
        if (!payload.contains("\"usage\"")) {
            return null;
        }
        try {
            Map<String, Object> chunk = (Map<String, Object>) mapper.readValue(payload, Map.class);
            if (chunk.get("usage") instanceof Map<?, ?> usage) {
                Object prompt = usage.get("prompt_tokens");
                Object completion = usage.get("completion_tokens");
                if (prompt instanceof Number p && completion instanceof Number c) {
                    return new int[]{p.intValue(), c.intValue()};
                }
            }
        } catch (RuntimeException e) {
            log.debug("Could not parse usage from chunk", e);
        }
        return null;
    }

    // ------------------------------------------------------------------ upstream

    private record Attempt(AliasRouter.ChainEntry entry, CompletionResult result, String failure, int retries) {
    }

    private Attempt callUpstream(Admitted admitted, Map<String, Object> body) {
        List<AliasRouter.ChainEntry> chain = preferHealthy(admitted, admitted.resolution().chain());
        String lastFailure = "No provider available";
        int retries = 0;
        for (AliasRouter.ChainEntry entry : chain) {
            Optional<ProviderAdapter> adapter = providers.adapter(entry.provider());
            if (adapter.isEmpty()) {
                lastFailure = missingProvider(entry.provider());
                continue;
            }
            for (int attempt = 1; attempt <= settings.retryMaxAttempts(); attempt++) {
                try {
                    CompletionResult result = adapter.get().complete(
                            new UpstreamCall(entry.model(), body), timeout());
                    health.recordSuccess(entry.provider(), result.upstreamLatencyMs());
                    Attempt served = new Attempt(entry, result, null, retries);
                    if (isFallback(admitted, served)) {
                        health.recordFallback(entry.provider());
                    }
                    return served;
                } catch (UpstreamException e) {
                    health.recordFailure(entry.provider());
                    lastFailure = e.getMessage();
                    log.warn("Attempt {}/{} on {} failed: {}", attempt, settings.retryMaxAttempts(),
                            entry.provider(), e.getMessage());
                    retries++;
                    boolean retrySameProvider = e.isTransient() && e.status() != 504
                            && attempt < settings.retryMaxAttempts();
                    if (!retrySameProvider) {
                        break; // move to the next provider in the chain
                    }
                    sleep(backoff(attempt));
                }
            }
        }
        return new Attempt(null, null, lastFailure, retries);
    }

    /**
     * Drops providers that the health window marks degraded, so a known bad
     * provider is skipped before it fails. When every candidate is degraded the
     * full chain is kept: a request must still be attempted, and the window lets
     * a provider recover once its old failures age out.
     */
    private List<AliasRouter.ChainEntry> preferHealthy(Admitted admitted, List<AliasRouter.ChainEntry> chain) {
        List<AliasRouter.ChainEntry> healthy = new ArrayList<>(chain.size());
        List<String> skipped = new ArrayList<>();
        for (AliasRouter.ChainEntry entry : chain) {
            if (health.isDegraded(entry.provider())) {
                skipped.add(entry.provider());
            } else {
                healthy.add(entry);
            }
        }
        if (skipped.isEmpty()) {
            return chain;
        }
        if (healthy.isEmpty()) {
            log.warn("Every provider for {} is degraded; trying the chain anyway", admitted.requestedModel());
            return chain;
        }
        log.info("Skipping degraded provider(s) {} for {}", skipped, admitted.requestedModel());
        return List.copyOf(healthy);
    }

    /** Explains a provider that is configured but has no adapter, usually a missing key. */
    private String missingProvider(String provider) {
        GatewayConfig.ProviderConfig configured = config.providers().get(provider);
        String env = configured == null ? null : configured.apiKeyEnv();
        return env == null || env.isBlank()
                ? "Provider '" + provider + "' has no adapter"
                : "Provider '" + provider + "' is not registered: " + env + " is not set";
    }

    private void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private long backoff(int attempt) {
        return settings.retryInitialBackoffMs() * (1L << (attempt - 1));
    }

    private Duration timeout() {
        return Duration.ofMillis(settings.upstreamTimeoutMs());
    }

    private Map<String, Object> upstreamBody(ApiModels.ChatRequest request, boolean streaming) {
        Map<String, Object> body = new LinkedHashMap<>();
        List<Map<String, Object>> messages = new ArrayList<>();
        for (ApiModels.Message message : request.messages()) {
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("role", message.role());
            entry.put("content", message.text());
            messages.add(entry);
        }
        body.put("messages", messages);
        if (request.temperature() != null) {
            body.put("temperature", request.temperature());
        }
        if (request.maxTokens() != null) {
            body.put("max_tokens", request.maxTokens());
        }
        if (streaming) {
            body.put("stream", true);
        }
        return body;
    }

    // ------------------------------------------------------------------- helpers

    /** Every data-plane response carries the header contract, rejections included. */
    private Map<String, String> errorHeaders() {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("x-prism-provider", "gateway");
        headers.put("x-prism-cache", "miss");
        headers.put("x-prism-fallback", "false");
        headers.put("x-prism-cost-usd", "0");
        return headers;
    }

    /** A streaming response has no final cost when the headers go out, so cost may be null. */
    private Map<String, String> servedHeaders(AliasRouter.ChainEntry entry, boolean fallback, BigDecimal cost) {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("x-prism-provider", entry.provider() + "/" + entry.model());
        headers.put("x-prism-cache", "miss");
        headers.put("x-prism-fallback", Boolean.toString(fallback));
        if (cost != null) {
            headers.put("x-prism-cost-usd", costs.header(cost));
        }
        return headers;
    }

    private RequestLogEntity newLog(Admitted admitted, String status) {
        return new RequestLogEntity(admitted.requestId())
                .key(admitted.key().getVirtualKey())
                .requested(admitted.requestedModel())
                .status(status)
                .routeReason(admitted.resolution().reason())
                .createdAt(Instant.now());
    }

    private void recordSuccess(Admitted admitted, Attempt attempt, BigDecimal cost, int promptTokens,
                               int completionTokens, long latencyMs, boolean streamed) {
        requestLog.save(newLog(admitted, "ok")
                .resolved(attempt.entry().provider(), attempt.entry().model())
                .tokens(promptTokens, completionTokens)
                .cost(cost)
                .cache("miss")
                .fallback(isFallback(admitted, attempt))
                .retries(attempt.retries())
                .latency(latencyMs, attempt.result() == null ? null : attempt.result().upstreamLatencyMs())
                .streamed(streamed));
    }

    private boolean isFallback(Admitted admitted, Attempt attempt) {
        return !admitted.resolution().primary().equals(attempt.entry());
    }

    private void recordFailure(Admitted admitted, Attempt attempt, long started) {
        requestLog.save(newLog(admitted, "upstream_error")
                .cost(BigDecimal.ZERO)
                .cache("miss")
                .fallback(false)
                .retries(attempt.retries())
                .latency(elapsedMs(started), null)
                .streamed(false));
    }

    private void recordRejection(Rejected rejected) {
        requestLog.save(new RequestLogEntity(rejected.requestId())
                .key(rejected.key() == null ? null : rejected.key().getVirtualKey())
                .requested(rejected.requestedModel())
                .status(statusOf(rejected.error().type()))
                .cost(BigDecimal.ZERO)
                .cache("miss")
                .fallback(false)
                .latency(0, null)
                .streamed(false)
                .createdAt(Instant.now()));
    }

    private String statusOf(String errorType) {
        return switch (errorType == null ? "" : errorType.toLowerCase(Locale.ROOT)) {
            case "authentication_error" -> "rejected_auth";
            case "model_not_allowed" -> "rejected_allowlist";
            case "rate_limit_exceeded" -> "rejected_rate_limit";
            case "budget_exceeded" -> "rejected_budget";
            case "invalid_request_error" -> "rejected_bad_request";
            case "not_found_error" -> "rejected_not_found";
            default -> "error";
        };
    }

    private long elapsedMs(long startedNanos) {
        return (System.nanoTime() - startedNanos) / 1_000_000;
    }

    private long elapsedMs(Instant startedAt) {
        return Duration.between(startedAt, Instant.now()).toMillis();
    }

    private ApiModels.ChatCompletion parseCompletion(String json) {
        try {
            return mapper.readValue(json, ApiModels.ChatCompletion.class);
        } catch (RuntimeException e) {
            log.warn("Cached completion could not be parsed", e);
            return null;
        }
    }
}

package com.prism.gateway.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.time.Instant;

/** One row per data-plane request, including every rejection. */
@Entity
@Table(name = "request_log", indexes = {
        @Index(name = "idx_request_log_key_created", columnList = "virtual_key, created_at")
})
public class RequestLogEntity {

    @Id
    @Column(name = "request_id", length = 64)
    private String requestId;

    @Column(name = "virtual_key", length = 160)
    private String virtualKey;

    @Column(name = "requested_model", length = 128)
    private String requestedModel;

    @Column(name = "resolved_provider", length = 64)
    private String resolvedProvider;

    @Column(name = "resolved_model", length = 128)
    private String resolvedModel;

    @Column(nullable = false, length = 40)
    private String status;

    @Column(name = "prompt_tokens", nullable = false)
    private long promptTokens;

    @Column(name = "completion_tokens", nullable = false)
    private long completionTokens;

    @Column(name = "cost_usd", nullable = false, precision = 18, scale = 12)
    private BigDecimal costUsd = BigDecimal.ZERO;

    @Column(nullable = false, length = 8)
    private String cache = "miss";

    @Column(nullable = false)
    private boolean fallback;

    @Column(name = "route_reason", length = 512)
    private String routeReason;

    @Column(nullable = false)
    private int retries;

    @Column(name = "latency_ms", nullable = false)
    private long latencyMs;

    @Column(name = "upstream_latency_ms")
    private Long upstreamLatencyMs;

    @Column(nullable = false)
    private boolean streamed;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    protected RequestLogEntity() {
    }

    public RequestLogEntity(String requestId) {
        this.requestId = requestId;
    }

    public String getRequestId() {
        return requestId;
    }

    public String getVirtualKey() {
        return virtualKey;
    }

    public String getRequestedModel() {
        return requestedModel;
    }

    public String getResolvedProvider() {
        return resolvedProvider;
    }

    public String getResolvedModel() {
        return resolvedModel;
    }

    public String getStatus() {
        return status;
    }

    public long getPromptTokens() {
        return promptTokens;
    }

    public long getCompletionTokens() {
        return completionTokens;
    }

    public BigDecimal getCostUsd() {
        return costUsd;
    }

    public String getCache() {
        return cache;
    }

    public boolean isFallback() {
        return fallback;
    }

    public String getRouteReason() {
        return routeReason;
    }

    public int getRetries() {
        return retries;
    }

    public long getLatencyMs() {
        return latencyMs;
    }

    public Long getUpstreamLatencyMs() {
        return upstreamLatencyMs;
    }

    public boolean isStreamed() {
        return streamed;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public RequestLogEntity key(String key) {
        this.virtualKey = key;
        return this;
    }

    public RequestLogEntity requested(String model) {
        this.requestedModel = model;
        return this;
    }

    public RequestLogEntity resolved(String provider, String model) {
        this.resolvedProvider = provider;
        this.resolvedModel = model;
        return this;
    }

    public RequestLogEntity status(String status) {
        this.status = status;
        return this;
    }

    public RequestLogEntity tokens(long prompt, long completion) {
        this.promptTokens = prompt;
        this.completionTokens = completion;
        return this;
    }

    public RequestLogEntity cost(BigDecimal cost) {
        this.costUsd = cost;
        return this;
    }

    public RequestLogEntity cache(String cache) {
        this.cache = cache;
        return this;
    }

    public RequestLogEntity fallback(boolean fallback) {
        this.fallback = fallback;
        return this;
    }

    public RequestLogEntity routeReason(String reason) {
        this.routeReason = reason;
        return this;
    }

    public RequestLogEntity retries(int retries) {
        this.retries = retries;
        return this;
    }

    public RequestLogEntity latency(long totalMs, Long upstreamMs) {
        this.latencyMs = totalMs;
        this.upstreamLatencyMs = upstreamMs;
        return this;
    }

    public RequestLogEntity streamed(boolean streamed) {
        this.streamed = streamed;
        return this;
    }

    public RequestLogEntity createdAt(Instant createdAt) {
        this.createdAt = createdAt;
        return this;
    }
}

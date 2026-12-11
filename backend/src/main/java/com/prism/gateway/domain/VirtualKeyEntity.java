package com.prism.gateway.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.time.Instant;

/** A tenant identity plus its guardrail settings. Seeded from data/seed_keys.json. */
@Entity
@Table(name = "virtual_key")
public class VirtualKeyEntity {

    @Id
    @Column(name = "virtual_key", length = 160)
    private String virtualKey;

    @Column(nullable = false, length = 64)
    private String team;

    @Column(name = "monthly_budget_usd", nullable = false, precision = 18, scale = 6)
    private BigDecimal monthlyBudgetUsd;

    @Column(name = "requests_per_minute", nullable = false)
    private int requestsPerMinute;

    @Column(name = "tokens_per_minute", nullable = false)
    private int tokensPerMinute;

    @Column(name = "model_allowlist", nullable = false, length = 512)
    private String modelAllowlist;

    @Column(name = "cache_enabled", nullable = false)
    private boolean cacheEnabled;

    @Column(name = "cache_threshold", nullable = false)
    private double cacheThreshold;

    @Column(nullable = false, length = 32)
    private String status = "active";

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    protected VirtualKeyEntity() {
    }

    public VirtualKeyEntity(String virtualKey, String team, BigDecimal monthlyBudgetUsd,
                            int requestsPerMinute, int tokensPerMinute, String modelAllowlist,
                            boolean cacheEnabled, double cacheThreshold) {
        this.virtualKey = virtualKey;
        this.team = team;
        this.monthlyBudgetUsd = monthlyBudgetUsd;
        this.requestsPerMinute = requestsPerMinute;
        this.tokensPerMinute = tokensPerMinute;
        this.modelAllowlist = modelAllowlist;
        this.cacheEnabled = cacheEnabled;
        this.cacheThreshold = cacheThreshold;
        this.createdAt = Instant.now();
    }

    public String getVirtualKey() {
        return virtualKey;
    }

    public String getTeam() {
        return team;
    }

    public BigDecimal getMonthlyBudgetUsd() {
        return monthlyBudgetUsd;
    }

    public int getRequestsPerMinute() {
        return requestsPerMinute;
    }

    public int getTokensPerMinute() {
        return tokensPerMinute;
    }

    public String getModelAllowlist() {
        return modelAllowlist;
    }

    public boolean isCacheEnabled() {
        return cacheEnabled;
    }

    public double getCacheThreshold() {
        return cacheThreshold;
    }

    public String getStatus() {
        return status;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public boolean allows(String modelOrAlias) {
        for (String allowed : modelAllowlist.split(",")) {
            if (allowed.trim().equals(modelOrAlias)) {
                return true;
            }
        }
        return false;
    }
}

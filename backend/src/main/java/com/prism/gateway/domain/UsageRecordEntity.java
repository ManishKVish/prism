package com.prism.gateway.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.math.BigDecimal;

/**
 * Monthly spend aggregate per key. Read by the usage API; written only by
 * BudgetService through atomic JDBC statements, so there are no setters here.
 */
@Entity
@Table(name = "usage_record")
public class UsageRecordEntity {

    @Id
    @Column(name = "id", length = 200)
    private String id;

    @Column(name = "virtual_key", nullable = false, length = 160)
    private String virtualKey;

    @Column(nullable = false, length = 7)
    private String period;

    @Column(name = "spent_usd", nullable = false, precision = 18, scale = 12)
    private BigDecimal spentUsd = BigDecimal.ZERO;

    @Column(name = "reserved_usd", nullable = false, precision = 18, scale = 12)
    private BigDecimal reservedUsd = BigDecimal.ZERO;

    @Column(nullable = false)
    private long requests;

    @Column(name = "prompt_tokens", nullable = false)
    private long promptTokens;

    @Column(name = "completion_tokens", nullable = false)
    private long completionTokens;

    @Column(name = "cache_hits", nullable = false)
    private long cacheHits;

    protected UsageRecordEntity() {
    }

    public UsageRecordEntity(String virtualKey, String period) {
        this.id = virtualKey + ":" + period;
        this.virtualKey = virtualKey;
        this.period = period;
    }

    public String getId() {
        return id;
    }

    public String getVirtualKey() {
        return virtualKey;
    }

    public String getPeriod() {
        return period;
    }

    public BigDecimal getSpentUsd() {
        return spentUsd;
    }

    public BigDecimal getReservedUsd() {
        return reservedUsd;
    }

    public long getRequests() {
        return requests;
    }

    public long getPromptTokens() {
        return promptTokens;
    }

    public long getCompletionTokens() {
        return completionTokens;
    }

    public long getCacheHits() {
        return cacheHits;
    }
}

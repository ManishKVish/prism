package com.prism.gateway.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Lob;
import jakarta.persistence.Table;

import java.time.Instant;

/**
 * A cached completion. Scoped by virtual key: a lookup never crosses tenants.
 * The prompt is stored as a lexical embedding plus its normalised token key.
 */
@Entity
@Table(name = "cache_entry", indexes = {
        @Index(name = "idx_cache_key_model", columnList = "virtual_key, model")
})
public class CacheEntryEntity {

    @Id
    @Column(name = "id", length = 40)
    private String id;

    @Column(name = "virtual_key", nullable = false, length = 160)
    private String virtualKey;

    @Column(nullable = false, length = 128)
    private String model;

    @Column(name = "prompt_key", nullable = false, length = 1000)
    private String promptKey;

    /**
     * Which source made the vector: "lexical" for the word matcher, or the
     * provider model id. Null means a row written before this column existed,
     * which was always the word matcher.
     */
    @Column(name = "embedding_model", length = 64)
    private String embeddingModel;

    @Lob
    @Column(nullable = false)
    private String vector;

    @Lob
    @Column(name = "response_body", nullable = false)
    private String responseBody;

    @Column(name = "completion_id", nullable = false, length = 64)
    private String completionId;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "hit_count", nullable = false)
    private int hitCount;

    protected CacheEntryEntity() {
    }

    public CacheEntryEntity(String id, String virtualKey, String model, String promptKey,
                            String embeddingModel, String vector, String responseBody,
                            String completionId, Instant expiresAt) {
        this.id = id;
        this.virtualKey = virtualKey;
        this.model = model;
        this.promptKey = promptKey;
        this.embeddingModel = embeddingModel;
        this.vector = vector;
        this.responseBody = responseBody;
        this.completionId = completionId;
        this.expiresAt = expiresAt;
        this.createdAt = Instant.now();
    }

    public String getId() {
        return id;
    }

    public String getVirtualKey() {
        return virtualKey;
    }

    public String getModel() {
        return model;
    }

    public String getPromptKey() {
        return promptKey;
    }

    /** Never null: a row from before the column existed was written by the word matcher. */
    public String getEmbeddingModel() {
        return embeddingModel == null ? "lexical" : embeddingModel;
    }

    public String getVector() {
        return vector;
    }

    public String getResponseBody() {
        return responseBody;
    }

    public String getCompletionId() {
        return completionId;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }

    public int getHitCount() {
        return hitCount;
    }

    public void hit() {
        hitCount++;
    }
}

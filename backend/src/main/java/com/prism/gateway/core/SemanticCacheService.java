package com.prism.gateway.core;

import com.prism.gateway.config.PrismSettings;
import com.prism.gateway.domain.CacheEntryEntity;
import com.prism.gateway.domain.CacheEntryRepository;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Per-key semantic response cache. A lookup only reads entries of the calling
 * key, so two tenants can never share a response.
 *
 * <p>Matching combines cosine similarity over a lexical embedding with a
 * containment coefficient (see {@link SemanticScorer}). Weights and the
 * per-key threshold come from the seed data.
 */
@Component
public class SemanticCacheService {

    private final CacheEntryRepository repository;
    private final LexicalEmbedding embedding;
    private final SemanticScorer scorer;
    private final PrismSettings settings;
    private final ObjectMapper mapper;

    public SemanticCacheService(CacheEntryRepository repository, LexicalEmbedding embedding,
                                SemanticScorer scorer, PrismSettings settings, ObjectMapper mapper) {
        this.repository = repository;
        this.embedding = embedding;
        this.scorer = scorer;
        this.settings = settings;
        this.mapper = mapper;
    }

    @Transactional
    public Optional<CacheEntryEntity> lookup(String virtualKey, String model, String prompt, double threshold) {
        LexicalEmbedding.Embedding probe = embedding.embed(prompt);
        List<CacheEntryEntity> candidates = repository
                .findByVirtualKeyAndModelAndExpiresAtAfter(virtualKey, model, Instant.now());
        CacheEntryEntity best = null;
        double bestScore = 0;
        for (CacheEntryEntity candidate : candidates) {
            double score = scorer.score(probe, readVector(candidate.getVector()),
                    embedding.tokensOf(candidate.getPromptKey()));
            if (score > bestScore) {
                bestScore = score;
                best = candidate;
            }
        }
        if (best == null || bestScore + 1e-9 < threshold) {
            return Optional.empty();
        }
        best.hit();
        repository.save(best);
        return Optional.of(best);
    }

    @Transactional
    public void store(String virtualKey, String model, String prompt, String responseBody, String completionId) {
        LexicalEmbedding.Embedding embedded = embedding.embed(prompt);
        String vectorJson;
        try {
            vectorJson = mapper.writeValueAsString(embedded.vector());
        } catch (RuntimeException e) {
            return; // the cache is an optimisation: never fail a request because of it
        }
        Instant expiresAt = Instant.now().plus(settings.cacheTtlHours(), ChronoUnit.HOURS);
        repository.save(new CacheEntryEntity(UUID.randomUUID().toString(), virtualKey, model,
                embedded.promptKey(), vectorJson, responseBody, completionId, expiresAt));
        evictExpired();
        evictOverflow(virtualKey);
    }

    private void evictOverflow(String virtualKey) {
        long count = repository.countByVirtualKey(virtualKey);
        int overflow = (int) (count - settings.cacheMaxEntriesPerKey());
        if (overflow <= 0) {
            return;
        }
        List<CacheEntryEntity> oldest = repository.findByVirtualKeyOrderByCreatedAtAsc(
                virtualKey, Limit.of(overflow));
        repository.deleteAll(oldest);
    }

    private void evictExpired() {
        repository.deleteByExpiresAtBefore(Instant.now());
    }

    private float[] readVector(String json) {
        try {
            List<?> values = mapper.readValue(json, List.class);
            float[] vector = new float[values.size()];
            for (int i = 0; i < values.size(); i++) {
                vector[i] = ((Number) values.get(i)).floatValue();
            }
            return vector;
        } catch (RuntimeException e) {
            return new float[0];
        }
    }
}

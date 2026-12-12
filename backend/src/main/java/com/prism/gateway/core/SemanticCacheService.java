package com.prism.gateway.core;

import com.prism.gateway.config.PrismSettings;
import com.prism.gateway.domain.CacheEntryEntity;
import com.prism.gateway.domain.CacheEntryRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Per-key semantic response cache. A lookup only reads entries of the calling
 * key, so two tenants can never share a response.
 *
 * <p>Three steps, cheapest first:
 * <ol>
 *   <li><b>exact</b>: the same normalised words. No embedding call.</li>
 *   <li><b>semantic</b>: cosine over a real embedding model, when it is on.</li>
 *   <li><b>lexical</b>: the built-in word matcher (cosine plus containment),
 *       also used whenever the embedding call is off or fails.</li>
 * </ol>
 *
 * <p>{@link #probe(String)} decides which source one request uses, and the same
 * probe is passed to {@link #store}, so a single request never computes two
 * vectors and never stores one it did not compare with.
 */
@Component
public class SemanticCacheService {

    private static final Logger log = LoggerFactory.getLogger(SemanticCacheService.class);

    /** The vector used for one request, and which source made it. */
    public record Probe(String embeddingModel, float[] vector, String promptKey) {

        public static final String LEXICAL = "lexical";

        public boolean semantic() {
            return !LEXICAL.equals(embeddingModel);
        }
    }

    /** A cache hit, plus how it was found, so the response header can say. */
    public record Hit(CacheEntryEntity entry, String match, double score) {
    }

    /**
     * The result of one lookup. {@code probe} is the vector that was used, and
     * is null on a hit: there is nothing to store, so no vector is needed.
     */
    public record Lookup(Optional<Hit> hit, Probe probe) {

        public static Lookup of(Hit hit) {
            return new Lookup(Optional.of(hit), null);
        }

        public static Lookup miss(Probe probe) {
            return new Lookup(Optional.empty(), probe);
        }
    }

    private final CacheEntryRepository repository;
    private final LexicalEmbedding embedding;
    private final SemanticScorer scorer;
    private final EmbeddingSource source;
    private final PrismSettings settings;
    private final ObjectMapper mapper;

    public SemanticCacheService(CacheEntryRepository repository, LexicalEmbedding embedding,
                                SemanticScorer scorer, EmbeddingSource source, PrismSettings settings,
                                ObjectMapper mapper) {
        this.repository = repository;
        this.embedding = embedding;
        this.scorer = scorer;
        this.source = source;
        this.settings = settings;
        this.mapper = mapper;
    }

    /**
     * The vector for one request. Uses the embedding model when it is available
     * and falls back to the word matcher on any failure, because the cache must
     * never fail a request.
     */
    public Probe probe(String prompt) {
        LexicalEmbedding.Embedding wordEmbedding = embedding.embed(prompt);
        if (source.available()) {
            try {
                return new Probe(source.modelId(), source.embed(prompt), wordEmbedding.promptKey());
            } catch (RuntimeException e) {
                log.warn("Embedding lookup failed ({}); the word matcher answers this request",
                        e.getMessage());
            }
        }
        return new Probe(Probe.LEXICAL, wordEmbedding.vector(), wordEmbedding.promptKey());
    }

    /**
     * Exact match first: it needs no embedding call, so a literal repeat stays
     * as fast as it was before the embedding model existed. Only a miss pays
     * for a vector.
     */
    @Transactional
    public Lookup lookup(String virtualKey, String model, String prompt, double lexicalThreshold) {
        Instant now = Instant.now();

        String promptKey = String.join(" ", embedding.tokenise(prompt));
        List<CacheEntryEntity> exact = repository.findExact(virtualKey, model, promptKey, now);
        if (!exact.isEmpty()) {
            return Lookup.of(touch(exact.getFirst(), "exact", 1.0));
        }

        Probe probe = probe(prompt);
        double threshold = probe.semantic() ? settings.cacheEmbeddingThreshold() : lexicalThreshold;
        List<CacheEntryEntity> candidates = repository.findCandidates(virtualKey, model, now, probe.embeddingModel());
        CacheEntryEntity best = null;
        double bestScore = 0;
        for (CacheEntryEntity candidate : candidates) {
            double score = probe.semantic()
                    ? scorer.scoreVectors(probe.vector(), readVector(candidate.getVector()))
                    : scorer.score(new LexicalEmbedding.Embedding(probe.vector(),
                            embedding.tokensOf(probe.promptKey()), probe.promptKey()),
                            readVector(candidate.getVector()),
                            embedding.tokensOf(candidate.getPromptKey()));
            if (score > bestScore) {
                bestScore = score;
                best = candidate;
            }
        }
        if (best == null || bestScore + 1e-9 < threshold) {
            return Lookup.miss(probe);
        }
        return Lookup.of(touch(best, probe.semantic() ? "semantic" : "lexical", bestScore));
    }

    @Transactional
    public void store(String virtualKey, String model, String responseBody, String completionId, Probe probe) {
        // A blank answer is not worth replaying: a cache hit would hand the
        // next request an empty reply. Reasons for one: a low max_tokens with a
        // reasoning model, a provider that ran out of quota, a filtered answer.
        if (hasNoAnswerText(responseBody)) {
            log.info("Answer text is empty; not cached for key {} model {}", virtualKey, model);
            return;
        }
        String vectorJson;
        try {
            vectorJson = mapper.writeValueAsString(probe.vector());
        } catch (RuntimeException e) {
            return; // the cache is an optimisation: never fail a request because of it
        }
        Instant expiresAt = Instant.now().plus(settings.cacheTtlHours(), ChronoUnit.HOURS);
        repository.save(new CacheEntryEntity(UUID.randomUUID().toString(), virtualKey, model,
                probe.promptKey(), probe.embeddingModel(), vectorJson, responseBody, completionId, expiresAt));
        evictExpired();
        evictOverflow(virtualKey);
    }

    /** True when the stored body holds no answer text, or cannot be read back. */
    @SuppressWarnings("unchecked")
    boolean hasNoAnswerText(String responseBody) {
        try {
            Map<String, Object> body = mapper.readValue(responseBody, Map.class);
            if (!(body.get("choices") instanceof List<?> choices) || choices.isEmpty()) {
                return true;
            }
            if (!(choices.getFirst() instanceof Map<?, ?> choice)
                    || !(choice.get("message") instanceof Map<?, ?> message)
                    || !(message.get("content") instanceof String content)) {
                return true;
            }
            return content.isBlank();
        } catch (RuntimeException e) {
            return true; // an unreadable body would replay as an error
        }
    }

    private Hit touch(CacheEntryEntity entry, String match, double score) {
        entry.hit();
        repository.save(entry);
        log.debug("Cache {} hit for key {} at {}", match, entry.getVirtualKey(), score);
        return new Hit(entry, match, score);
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

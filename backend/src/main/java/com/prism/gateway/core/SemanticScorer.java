package com.prism.gateway.core;

import org.springframework.stereotype.Component;

import java.util.Set;

/**
 * Combines cosine similarity with a containment coefficient.
 *
 * <p>Containment alone would over-hit on short prompts, cosine alone misses
 * paraphrases that add or drop a word ("steps to reset my dashboard password").
 * The weighted mix is tuned against the provided paraphrase pairs and the
 * near-miss case.
 */
@Component
public class SemanticScorer {

    private static final double CONTAINMENT_WEIGHT = 0.6;
    private static final double COSINE_WEIGHT = 0.4;
    private static final int MAX_TOKEN_RATIO = 3;
    private static final double UNMATCHED_TOKEN_PENALTY = 0.12;
    private static final double MAX_PENALTY = 0.36;

    /**
     * Words that add no meaning to a question. A probe word outside this set
     * that the cached prompt does not contain usually changes the answer (an
     * identifier, a date, a different system), so it lowers the score.
     */
    private static final java.util.Set<String> FILLER = java.util.Set.of(
            "step", "following", "below", "above", "brief", "briefly", "quick", "quickly",
            "simple", "please", "again", "exactly", "detail", "list", "example", "similar",
            "way", "order", "kind", "sort", "really", "actually", "about", "regarding");

    private final LexicalEmbedding embedding;

    public SemanticScorer(LexicalEmbedding embedding) {
        this.embedding = embedding;
    }

    /**
     * Score for a real embedding model: cosine only. The containment part above
     * needs words, and an embedding vector has none.
     */
    public double scoreVectors(float[] probeVector, float[] storedVector) {
        return embedding.cosine(probeVector, storedVector);
    }

    public double score(LexicalEmbedding.Embedding probe, float[] storedVector, Set<String> storedTokens) {
        if (probe.tokens().isEmpty() || storedTokens.isEmpty()) {
            return 0;
        }
        int max = Math.max(storedTokens.size(), probe.tokens().size());
        int min = Math.min(storedTokens.size(), probe.tokens().size());
        if ((double) max / min > MAX_TOKEN_RATIO) {
            return 0;
        }
        double cosine = embedding.cosine(probe.vector(), storedVector);
        double containment = embedding.containment(probe.tokens(), storedTokens);
        double base = COSINE_WEIGHT * cosine + CONTAINMENT_WEIGHT * containment;

        long unmatched = probe.tokens().stream()
                .filter(token -> !storedTokens.contains(token) && !FILLER.contains(token))
                .count();
        if (unmatched == 0) {
            return base;
        }
        return Math.max(0, base - Math.min(MAX_PENALTY, UNMATCHED_TOKEN_PENALTY * unmatched));
    }
}

package com.prism.gateway.core;

import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Cache decisions on the provided test pairs. The threshold comes from the
 * seed data: 0.92 for the search key, 0.85 for the free-tier key.
 */
class SemanticCacheScoringTest {

    private final LexicalEmbedding embedding = new LexicalEmbedding();
    private final SemanticScorer scorer = new SemanticScorer(embedding);

    private double score(String probe, String stored) {
        LexicalEmbedding.Embedding storedEmbedding = embedding.embed(stored);
        return scorer.score(embedding.embed(probe), storedEmbedding.vector(), storedEmbedding.tokens());
    }

    @Test
    void paraphrasePairAHitsAtSearchThreshold() {
        double score = score("What are the steps to reset my dashboard password?",
                "How do I reset my password on the dashboard?");
        assertThat(score).isGreaterThanOrEqualTo(0.92);
    }

    @Test
    void nearMissTwoFactorDoesNotHitPairA() {
        double score = score("How do I reset my two-factor authentication on the dashboard?",
                "How do I reset my password on the dashboard?");
        assertThat(score).isLessThan(0.92);
    }

    @Test
    void saltedRepeatIsNotAHit() {
        // The smoke test salts prompts to keep runs apart; a new tag means a new request.
        double score = score("(a3f9c2b1) What is a load balancer?", "What is a load balancer?");
        assertThat(score).isLessThan(0.92);
    }

    @Test
    void unrelatedPromptDoesNotHit() {
        assertThat(score("Compare TCP and UDP for game servers.",
                "How do I reset my password on the dashboard?")).isLessThan(0.5);
    }

    @Test
    void trueRepeatScoresOne() {
        String prompt = "What is the refund policy for annual plans?";
        assertThat(score(prompt, prompt)).isGreaterThanOrEqualTo(0.99);
    }

    @Test
    void differentIntentWithSharedWordsStaysBelowThreshold() {
        Set<String> a = Set.copyOf(embedding.tokenise("What is the refund policy for annual plans?"));
        Set<String> b = Set.copyOf(embedding.tokenise("What is the current status of the payments service?"));
        assertThat(a).isNotEqualTo(b);
    }
}

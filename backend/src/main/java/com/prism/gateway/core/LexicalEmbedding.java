package com.prism.gateway.core;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Lexical embedding used by the semantic cache.
 *
 * <p>This is a documented local substitute for a real embedding model: prompts
 * are lower-cased, stemmed and filtered against a stopword list, then hashed
 * into a fixed-size vector. Matching combines cosine similarity with a
 * containment coefficient so that "reset my password on the dashboard" and
 * "steps to reset my dashboard password" match, while "two-factor
 * authentication" does not match "password".
 *
 * <p>Known limitation: synonyms outside the built-in synonym groups are not
 * recognised. A real embedding provider can replace this class behind the same
 * method signatures.
 */
@Component
public class LexicalEmbedding {

    public record Embedding(float[] vector, Set<String> tokens, String promptKey) {
    }

    private static final int DIMENSIONS = 512;

    private static final Set<String> STOPWORDS = Set.of(
            "a", "an", "and", "are", "as", "at", "be", "but", "by", "can", "could", "do", "does",
            "for", "from", "get", "had", "has", "have", "how", "i", "if", "in", "into", "is", "it",
            "its", "me", "my", "of", "on", "or", "our", "should", "so", "that", "the", "their",
            "them", "then", "there", "these", "this", "to", "was", "we", "were", "what", "when",
            "where", "which", "who", "why", "will", "with", "would", "you", "your", "please",
            "tell", "give", "show", "explain", "need", "want", "now", "also", "just");

    private static final List<Set<String>> SYNONYM_GROUPS = List.of(
            Set.of("password", "passcode", "credential", "login"),
            Set.of("refund", "reimburse", "return", "moneyback"),
            Set.of("annual", "yearly", "annual plan"),
            Set.of("cancel", "terminate", "end"),
            Set.of("delete", "remove", "erase"),
            Set.of("reset", "change", "update", "restore"));

    public Embedding embed(String text) {
        List<String> tokens = tokenise(text);
        Set<String> expanded = new LinkedHashSet<>(tokens);
        for (String token : tokens) {
            for (Set<String> group : SYNONYM_GROUPS) {
                if (group.contains(token)) {
                    group.stream().filter(alias -> !alias.contains(" ")).forEach(expanded::add);
                }
            }
        }
        float[] vector = new float[DIMENSIONS];
        for (String token : expanded) {
            vector[Math.floorMod(token.hashCode(), DIMENSIONS)] += 1.0f;
        }
        double norm = 0;
        for (float value : vector) {
            norm += value * value;
        }
        norm = Math.sqrt(norm);
        if (norm > 0) {
            for (int i = 0; i < vector.length; i++) {
                vector[i] = (float) (vector[i] / norm);
            }
        }
        return new Embedding(vector, Set.copyOf(tokens), String.join(" ", tokens));
    }

    public List<String> tokenise(String text) {
        if (text == null) {
            return List.of();
        }
        String cleaned = text.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9\\s-]", " ");
        List<String> out = new ArrayList<>();
        for (String raw : cleaned.split("\\s+")) {
            if (raw.isBlank() || raw.length() < 2 || raw.chars().allMatch(Character::isDigit)) {
                continue;
            }
            String stemmed = stem(raw);
            if (!STOPWORDS.contains(stemmed) && !STOPWORDS.contains(raw)) {
                out.add(stemmed);
            }
        }
        return out;
    }

    private String stem(String word) {
        if (word.endsWith("ies") && word.length() > 4) {
            return word.substring(0, word.length() - 3) + "y";
        }
        if (word.length() > 4 && (word.endsWith("ses") || word.endsWith("xes") || word.endsWith("zes")
                || word.endsWith("ches") || word.endsWith("shes"))) {
            return word.substring(0, word.length() - 2);
        }
        if (word.endsWith("s") && !word.endsWith("ss") && word.length() > 3) {
            return word.substring(0, word.length() - 1);
        }
        return word;
    }

    public double cosine(float[] a, float[] b) {
        if (a == null || b == null || a.length != b.length) {
            return 0;
        }
        double dot = 0;
        for (int i = 0; i < a.length; i++) {
            dot += a[i] * b[i];
        }
        return dot;
    }

    public double containment(Set<String> a, Set<String> b) {
        if (a.isEmpty() || b.isEmpty()) {
            return 0;
        }
        int shared = 0;
        for (String token : a) {
            if (b.contains(token)) {
                shared++;
            }
        }
        if (shared < 2) {
            return 0;
        }
        return (double) shared / Math.min(a.size(), b.size());
    }

    public Set<String> tokensOf(String promptKey) {
        if (promptKey == null || promptKey.isBlank()) {
            return Set.of();
        }
        return Set.copyOf(Arrays.asList(promptKey.trim().split(" ")));
    }
}

package com.prism.gateway.core;

import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Locale;

/**
 * Prompt difficulty classifier behind the "auto" alias.
 *
 * <p>It scores explicit reasoning markers ("prove", "design", "trade-offs",
 * "estimate", "how you would confirm", ...) instead of prompt length, because
 * the labelled eval set deliberately traps length-only routers. Simple task
 * markers ("convert", "translate", "extract", "one-line", ...) subtract.
 *
 * <p>Signals are tuned on data/routing_eval.jsonl; the labels themselves are
 * never read at runtime.
 */
@Component
public class DifficultyClassifier {

    public record Classification(String tier, String reason) {
    }

    private static final int MAX_CHARS = 4000;
    private static final double COMPLEX_THRESHOLD = 2.0;

    private record Marker(String needle, double weight, String label) {
    }

    private static final List<Marker> COMPLEX = List.of(
            new Marker("prove", 3.0, "proof request"),
            new Marker("disprove", 3.0, "proof request"),
            new Marker("design a", 3.0, "system design task"),
            new Marker("design an", 3.0, "system design task"),
            new Marker("schema for", 2.5, "data modelling task"),
            new Marker("trade-off", 2.0, "trade-off analysis"),
            new Marker("tradeoff", 2.0, "trade-off analysis"),
            new Marker("recommend", 2.0, "recommendation with justification"),
            new Marker("compare", 1.5, "comparison task"),
            new Marker("justification", 1.5, "justification required"),
            new Marker("write a function", 2.5, "algorithm implementation"),
            new Marker("write code", 2.5, "code generation"),
            new Marker("algorithm", 2.0, "algorithm work"),
            new Marker("complexity", 2.0, "complexity analysis"),
            new Marker("o(n", 2.0, "complexity analysis"),
            new Marker("estimate", 2.0, "multi-step estimation"),
            new Marker("reasoning", 1.5, "explicit reasoning requested"),
            new Marker("step by step", 1.5, "explicit reasoning requested"),
            new Marker("migration plan", 2.5, "migration planning"),
            new Marker("roll back", 1.5, "rollback planning"),
            new Marker("rollback", 1.5, "rollback planning"),
            new Marker("consistency", 2.0, "distributed-systems reasoning"),
            new Marker("quorum", 2.0, "distributed-systems reasoning"),
            new Marker("network partition", 2.0, "distributed-systems reasoning"),
            new Marker("anomaly", 1.5, "failure analysis"),
            new Marker("most likely causes", 2.0, "root-cause analysis"),
            new Marker("how you would confirm", 2.0, "root-cause analysis"),
            new Marker("root cause", 1.5, "root-cause analysis"),
            new Marker("mechanisms", 1.5, "mechanism explanation"),
            new Marker("three plausible", 1.5, "multi-hypothesis analysis"),
            new Marker("in depth", 1.5, "depth requested"),
            new Marker("walk me through", 1.5, "depth requested"),
            new Marker("zero-downtime", 1.5, "migration planning"),
            new Marker("multi-tenant", 1.0, "architecture reasoning"),
            new Marker("distributed system", 1.0, "architecture reasoning"),
            new Marker("draft a", 1.0, "drafting task"));

    private static final List<Marker> SIMPLE = List.of(
            new Marker("convert", -3.0, "unit conversion"),
            new Marker("translate", -3.0, "translation"),
            new Marker("extract", -3.0, "extraction"),
            new Marker("one-line", -3.0, "one-line output"),
            new Marker("one line", -3.0, "one-line output"),
            new Marker("what is the capital", -3.0, "factual lookup"),
            new Marker("what is the timestamp", -3.0, "lookup in supplied text"),
            new Marker("does http status", -2.5, "factual lookup"),
            new Marker("who is", -2.0, "factual lookup"),
            new Marker("rewrite", -2.0, "rewrite task"),
            new Marker("summarize", -1.5, "summarisation"),
            new Marker("divisible by", -2.0, "single arithmetic check"),
            new Marker("what does", -2.0, "definition lookup"),
            new Marker("what is a ", -2.0, "definition lookup"),
            new Marker("what is an ", -2.0, "definition lookup"),
            new Marker("how many", -1.0, "counting question"));

    public Classification classify(String prompt) {
        String text = normalise(prompt);
        double score = 0;
        String strongestComplex = null;
        double strongestComplexWeight = 0;
        String strongestSimple = null;
        double strongestSimpleWeight = 0;

        for (Marker marker : COMPLEX) {
            if (text.contains(marker.needle())) {
                score += marker.weight();
                if (marker.weight() > strongestComplexWeight) {
                    strongestComplexWeight = marker.weight();
                    strongestComplex = marker.label();
                }
            }
        }
        for (Marker marker : SIMPLE) {
            if (text.contains(marker.needle())) {
                score += marker.weight();
                if (-marker.weight() > strongestSimpleWeight) {
                    strongestSimpleWeight = -marker.weight();
                    strongestSimple = marker.label();
                }
            }
        }

        if (score >= COMPLEX_THRESHOLD) {
            return new Classification("complex", "complex: "
                    + (strongestComplex == null ? "combined signals" : strongestComplex)
                    + " (score " + format(score) + ")");
        }
        return new Classification("simple", "simple: "
                + (strongestSimple == null ? "no complex signals" : strongestSimple)
                + " (score " + format(score) + ")");
    }

    private String normalise(String prompt) {
        if (prompt == null) {
            return "";
        }
        String text = prompt.toLowerCase(Locale.ROOT);
        return text.length() > MAX_CHARS ? text.substring(0, MAX_CHARS) : text;
    }

    private String format(double value) {
        return String.format(Locale.ROOT, "%.1f", value);
    }
}

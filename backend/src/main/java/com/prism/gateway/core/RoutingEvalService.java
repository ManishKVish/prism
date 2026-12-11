package com.prism.gateway.core;

import com.prism.gateway.config.GatewayConfig;
import com.prism.gateway.config.PrismSettings;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * One-command routing evaluation over data/routing_eval.jsonl.
 *
 * <p>Also reports a length-only baseline (words > 45 => smart) so the value of
 * the classifier is measurable rather than asserted.
 */
@Service
public class RoutingEvalService {

    public record CaseResult(String id, String expected, String actual, boolean correct, String reason) {
    }

    public record Report(int total, int correct, double accuracy, int baselineCorrect,
                         double baselineAccuracy, List<CaseResult> cases) {
    }

    private static final int LENGTH_BASELINE_WORDS = 45;

    private final DifficultyClassifier classifier;
    private final GatewayConfig config;
    private final PrismSettings settings;
    private final ObjectMapper mapper;

    public RoutingEvalService(DifficultyClassifier classifier, GatewayConfig config,
                              PrismSettings settings, ObjectMapper mapper) {
        this.classifier = classifier;
        this.config = config;
        this.settings = settings;
        this.mapper = mapper;
    }

    @SuppressWarnings("unchecked")
    public Report run() throws IOException {
        Path file = settings.dataDir().resolve("routing_eval.jsonl");
        List<CaseResult> results = new ArrayList<>();
        int correct = 0;
        int baselineCorrect = 0;

        for (String line : Files.readAllLines(file)) {
            if (line.isBlank()) {
                continue;
            }
            Map<String, Object> row = (Map<String, Object>) mapper.readValue(line, Map.class);
            String expected = String.valueOf(row.get("expected_tier"));
            String prompt = String.valueOf(row.get("prompt"));

            DifficultyClassifier.Classification classification = classifier.classify(prompt);
            String tier = config.difficultyRoutes().get(classification.tier());
            String actual = tier == null ? "unknown" : tier;
            boolean ok = actual.equals(expected);
            if (ok) {
                correct++;
            }
            results.add(new CaseResult(String.valueOf(row.get("id")), expected, actual, ok,
                    classification.reason()));

            int words = prompt.isBlank() ? 0 : prompt.trim().split("\\s+").length;
            if ((words > LENGTH_BASELINE_WORDS ? "smart" : "fast").equals(expected)) {
                baselineCorrect++;
            }
        }

        double accuracy = results.isEmpty() ? 0 : (double) correct / results.size();
        double baseline = results.isEmpty() ? 0 : (double) baselineCorrect / results.size();
        return new Report(results.size(), correct, round(accuracy), baselineCorrect, round(baseline), results);
    }

    private double round(double value) {
        return Math.round(value * 1000) / 1000.0;
    }
}

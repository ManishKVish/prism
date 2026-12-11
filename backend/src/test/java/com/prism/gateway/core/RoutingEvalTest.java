package com.prism.gateway.core;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Runs the classifier over the provided labelled eval set. The labels are read
 * only here, never in production routing code.
 */
class RoutingEvalTest {

    private static final Map<String, String> TIER_OF_DIFFICULTY = Map.of("simple", "fast", "complex", "smart");

    @Test
    void classifierBeatsTheLengthBaseline() throws Exception {
        Path file = Path.of("../data/routing_eval.jsonl");
        assertThat(Files.exists(file)).as("routing eval file at " + file.toAbsolutePath()).isTrue();

        DifficultyClassifier classifier = new DifficultyClassifier();
        ObjectMapper mapper = new ObjectMapper();
        int total = 0;
        int correct = 0;
        int baselineCorrect = 0;
        StringBuilder misses = new StringBuilder();

        for (String line : Files.readAllLines(file)) {
            if (line.isBlank()) {
                continue;
            }
            @SuppressWarnings("unchecked")
            Map<String, Object> row = (Map<String, Object>) mapper.readValue(line, Map.class);
            String expected = String.valueOf(row.get("expected_tier"));
            String prompt = String.valueOf(row.get("prompt"));
            String actual = TIER_OF_DIFFICULTY.get(classifier.classify(prompt).tier());
            total++;
            if (expected.equals(actual)) {
                correct++;
            } else {
                misses.append(row.get("id")).append(": expected ").append(expected)
                        .append(" got ").append(actual).append(" | ").append(prompt).append('\n');
            }
            int words = prompt.trim().split("\\s+").length;
            if ((words > 45 ? "smart" : "fast").equals(expected)) {
                baselineCorrect++;
            }
        }

        double accuracy = (double) correct / total;
        double baseline = (double) baselineCorrect / total;
        System.out.printf("routing accuracy %.3f (%d/%d), length baseline %.3f, misses:%n%s%n",
                accuracy, correct, total, baseline, misses);
        assertThat(accuracy).isGreaterThanOrEqualTo(0.80);
        assertThat(accuracy).isGreaterThan(baseline);
    }
}

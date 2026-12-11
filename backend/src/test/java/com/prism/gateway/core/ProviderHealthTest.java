package com.prism.gateway.core;

import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProviderHealthTest {

    private final AtomicLong now = new AtomicLong(1_000_000);

    private ProviderHealth health(int windowSeconds) {
        return new ProviderHealth(windowSeconds, 0.5, now::get);
    }


    @SuppressWarnings("unchecked")
    private Map<String, Object> entry(ProviderHealth health, String provider) {
        return (Map<String, Object>) health.snapshot().get(provider);
    }

    @Test
    void failuresLeaveTheWindowAndTheProviderRecovers() {
        ProviderHealth health = health(60);
        for (int i = 0; i < 4; i++) {
            health.recordFailure("alpha");
        }
        assertEquals(4L, entry(health, "alpha").get("failed"));
        // Four failures are under MIN_SAMPLES, so routing still uses alpha.
        assertFalse(health.isDegraded("alpha"));
        assertTrue((boolean) entry(health, "alpha").get("healthy"));

        now.addAndGet(61_000);
        assertEquals(0L, entry(health, "alpha").get("failed"));
        assertEquals(0.0, entry(health, "alpha").get("error_rate"));
        assertTrue((boolean) entry(health, "alpha").get("healthy"));
    }

    @Test
    void onlyEventsInsideTheWindowCount() {
        ProviderHealth health = health(60);
        health.recordFailure("alpha");
        now.addAndGet(30_000);
        health.recordSuccess("alpha", 40);
        health.recordSuccess("alpha", 60);
        health.recordFallback("alpha");

        Map<String, Object> entry = entry(health, "alpha");
        assertEquals(2L, entry.get("ok"));
        assertEquals(1L, entry.get("failed"));
        assertEquals(1L, entry.get("fallbacks"));
        assertEquals(50L, entry.get("avg_latency_ms"));
        assertEquals(0.333, entry.get("error_rate"));

        now.addAndGet(31_000); // the failure is now 61 s old, the successes 31 s
        Map<String, Object> later = entry(health, "alpha");
        assertEquals(2L, later.get("ok"));
        assertEquals(0L, later.get("failed"));
        assertEquals(50L, later.get("avg_latency_ms"));
    }

    @Test
    void degradesOnlyAfterEnoughSamplesAndAtTheThreshold() {
        ProviderHealth health = health(60);
        health.recordFailure("alpha");
        health.recordSuccess("alpha", 10);
        assertFalse(health.isDegraded("alpha"), "one failure in two attempts is not enough evidence");

        for (int i = 0; i < 4; i++) {
            health.recordFailure("alpha"); // 5 failed of 6 attempts
        }
        assertTrue(health.isDegraded("alpha"));
        assertFalse((boolean) entry(health, "alpha").get("healthy"));

        // 30% failures stay below the 50% threshold, so traffic keeps flowing.
        ProviderHealth steady = health(60);
        for (int i = 0; i < 10; i++) {
            steady.recordSuccess("beta", 5);
        }
        for (int i = 0; i < 4; i++) {
            steady.recordFailure("beta");
        }
        assertFalse(steady.isDegraded("beta"));
        assertTrue((boolean) entry(steady, "beta").get("healthy"));
    }

    @Test
    void aDegradedProviderReturnsAfterItsFailuresAgeOut() {
        ProviderHealth health = health(60);
        for (int i = 0; i < 10; i++) {
            health.recordFailure("alpha");
        }
        assertTrue(health.isDegraded("alpha"));

        now.addAndGet(61_000);
        assertFalse(health.isDegraded("alpha"), "old failures must not keep a provider skipped forever");
    }

    @Test
    void slowProviderIsSkippedEvenWhenNothingFails() {
        ProviderHealth health = new ProviderHealth(60, 0.5, 1000, now::get);

        for (int i = 0; i < 4; i++) {
            health.recordSuccess("alpha", 4000);
        }
        assertFalse(health.isDegraded("alpha"), "four slow calls are under MIN_SAMPLES");

        health.recordSuccess("alpha", 4000);
        assertTrue(health.isDegraded("alpha"), "five slow calls with no failure must skip alpha");
        Map<String, Object> entry = entry(health, "alpha");
        assertEquals(0.0, entry.get("error_rate"), "no call failed, so the error rate stays at zero");
        assertEquals(4000L, entry.get("p95_latency_ms"));
        assertFalse((boolean) entry.get("healthy"));

        now.addAndGet(61_000);
        assertFalse(health.isDegraded("alpha"), "old slow calls must not keep a provider skipped");
    }

    @Test
    void latencyUnderTheLimitKeepsTheProvider() {
        ProviderHealth health = new ProviderHealth(60, 0.5, 1000, now::get);
        for (int i = 0; i < 10; i++) {
            health.recordSuccess("beta", 999);
        }
        assertFalse(health.isDegraded("beta"));
        assertEquals(999L, entry(health, "beta").get("p95_latency_ms"));
    }

    @Test
    void p95UsesTheNearestRankOfSuccessfulCalls() {
        ProviderHealth health = new ProviderHealth(60, 0.5, 100_000, now::get);
        for (int i = 1; i <= 20; i++) {
            health.recordSuccess("gamma", i * 10L);
        }
        // Rank ceil(0.95 * 20) = 19 of 20 sorted samples, so the 19th value wins.
        assertEquals(190L, entry(health, "gamma").get("p95_latency_ms"));
        assertEquals(105L, entry(health, "gamma").get("avg_latency_ms"));
    }

    @Test
    void reportsTheConfiguredWindowLength() {
        assertEquals(60, health(60).windowSeconds());
        assertEquals(0.5, health(60).errorRateThreshold());
        assertEquals(5000, health(60).p95LatencyMs());
    }
}

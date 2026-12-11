package com.prism.gateway.core;

import com.prism.gateway.config.GatewayConfig;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/**
 * Per-provider counters for the console and for routing.
 *
 * <p>Only events inside a sliding window count, so one burst of failures stops
 * marking a provider degraded once the window has passed. A provider is
 * degraded when its error rate in the window reaches
 * {@code degradation.error_rate_threshold} after at least {@value #MIN_SAMPLES}
 * attempts. Routing asks {@link #isDegraded(String)} before it sends traffic.
 * The window length and threshold come from the gateway config.
 */
@Component
public class ProviderHealth {

    /**
     * Attempts needed before routing may skip a provider. With fewer samples a
     * single failure reads as a 100% error rate and would remove a provider that
     * is only warming up.
     */
    public static final int MIN_SAMPLES = 5;

    private final Map<String, Deque<Event>> events = new ConcurrentHashMap<>();
    private final long windowMs;
    private final double errorRateThreshold;
    private final LongSupplier clock;

    private record Event(long atMillis, boolean ok, long latencyMs, boolean fallback) {
    }

    private record Tally(long ok, long failed, long fallbacks, long latencyMs) {
        long attempts() {
            return ok + failed;
        }

        double errorRate() {
            return attempts() == 0 ? 0.0 : (double) failed / attempts();
        }
    }

    @Autowired
    public ProviderHealth(GatewayConfig config) {
        this(config.degradation().windowSeconds(),
                config.degradation().errorRateThreshold(),
                System::currentTimeMillis);
    }

    /** Test seam: a fixed policy and a controllable clock. */
    ProviderHealth(int windowSeconds, double errorRateThreshold, LongSupplier clock) {
        this.windowMs = Math.max(1, windowSeconds) * 1000L;
        this.errorRateThreshold = errorRateThreshold;
        this.clock = clock;
    }

    public int windowSeconds() {
        return (int) (windowMs / 1000);
    }

    public double errorRateThreshold() {
        return errorRateThreshold;
    }

    public void recordSuccess(String provider, long latencyMs) {
        record(provider, new Event(clock.getAsLong(), true, Math.max(0, latencyMs), false));
    }

    public void recordFailure(String provider) {
        record(provider, new Event(clock.getAsLong(), false, 0, false));
    }

    public void recordFallback(String provider) {
        record(provider, new Event(clock.getAsLong(), false, 0, true));
    }

    /** True when routing should skip this provider for now. */
    public boolean isDegraded(String provider) {
        Deque<Event> queue = events.get(provider);
        if (queue == null) {
            return false;
        }
        Tally tally = tally(queue, clock.getAsLong() - windowMs);
        return tally.attempts() >= MIN_SAMPLES && tally.errorRate() >= errorRateThreshold;
    }

    public Map<String, Object> snapshot() {
        long cutoff = clock.getAsLong() - windowMs;
        Map<String, Object> out = new LinkedHashMap<>();
        events.forEach((provider, queue) -> {
            Tally tally = tally(queue, cutoff);
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("provider", provider);
            entry.put("ok", tally.ok());
            entry.put("failed", tally.failed());
            entry.put("fallbacks", tally.fallbacks());
            entry.put("error_rate", round(tally.errorRate()));
            entry.put("avg_latency_ms", tally.ok() == 0 ? 0 : tally.latencyMs() / tally.ok());
            entry.put("healthy", !isDegradedAt(tally));
            out.put(provider, entry);
        });
        return out;
    }

    private boolean isDegradedAt(Tally tally) {
        return tally.attempts() >= MIN_SAMPLES && tally.errorRate() >= errorRateThreshold;
    }

    private Tally tally(Deque<Event> queue, long cutoff) {
        long ok = 0;
        long failed = 0;
        long fallbacks = 0;
        long latencyMs = 0;
        synchronized (queue) {
            prune(queue, cutoff);
            for (Event event : queue) {
                if (event.fallback()) {
                    fallbacks++;
                } else if (event.ok()) {
                    ok++;
                    latencyMs += event.latencyMs();
                } else {
                    failed++;
                }
            }
        }
        return new Tally(ok, failed, fallbacks, latencyMs);
    }

    private void record(String provider, Event event) {
        Deque<Event> queue = events.computeIfAbsent(provider, ignored -> new ArrayDeque<>());
        long cutoff = event.atMillis() - windowMs;
        synchronized (queue) {
            queue.addLast(event);
            prune(queue, cutoff);
        }
    }

    private void prune(Deque<Event> queue, long cutoff) {
        while (!queue.isEmpty() && queue.peekFirst().atMillis() < cutoff) {
            queue.removeFirst();
        }
    }

    private double round(double value) {
        return Math.round(value * 1000) / 1000.0;
    }
}

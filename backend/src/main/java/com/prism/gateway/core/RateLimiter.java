package com.prism.gateway.core;

import org.springframework.stereotype.Component;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;

/**
 * Race-safe sliding-window limiter (single instance). Every acquire is one
 * atomic, lock-protected decision, so concurrent bursts cannot over-admit.
 * Distributed limiting across instances is out of scope.
 */
@Component
public class RateLimiter {

    private static final long WINDOW_MS = 60_000L;

    private final Map<String, Deque<Long>> requestLog = new HashMap<>();
    private final Map<String, Deque<TokenSample>> tokenLog = new HashMap<>();

    public record Decision(boolean allowed, String reason) {
    }

    private record TokenSample(long at, long tokens) {
    }

    public synchronized Decision tryAcquire(String key, int requestsPerMinute, int tokensPerMinute, int promptTokens) {
        long now = System.currentTimeMillis();
        Deque<Long> requests = requestLog.computeIfAbsent(key, ignored -> new ArrayDeque<>());
        prune(requests, now);
        if (requests.size() >= requestsPerMinute) {
            return new Decision(false, "requests_per_minute");
        }

        Deque<TokenSample> tokens = tokenLog.computeIfAbsent(key, ignored -> new ArrayDeque<>());
        pruneTokens(tokens, now);
        long used = 0;
        for (TokenSample sample : tokens) {
            used += sample.tokens();
        }
        if (tokensPerMinute > 0 && used + promptTokens > tokensPerMinute) {
            return new Decision(false, "tokens_per_minute");
        }

        requests.addLast(now);
        if (promptTokens > 0) {
            tokens.addLast(new TokenSample(now, promptTokens));
        }
        return new Decision(true, null);
    }

    private void prune(Deque<Long> samples, long now) {
        while (!samples.isEmpty() && now - samples.peekFirst() >= WINDOW_MS) {
            samples.removeFirst();
        }
    }

    private void pruneTokens(Deque<TokenSample> samples, long now) {
        while (!samples.isEmpty() && now - samples.peekFirst().at() >= WINDOW_MS) {
            samples.removeFirst();
        }
    }

    /** Test helper: forget all windows. */
    public synchronized void reset() {
        requestLog.clear();
        tokenLog.clear();
    }
}

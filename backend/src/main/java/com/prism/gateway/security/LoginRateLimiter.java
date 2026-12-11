package com.prism.gateway.security;

import org.springframework.stereotype.Component;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * Stops password guessing on {@code /auth/login}. It counts failed attempts per
 * username and client address in a one-minute window, in memory. A successful
 * sign-in clears the count. One instance only, like the request rate limiter.
 */
@Component
public class LoginRateLimiter {

    /** Failed attempts that one username and address may make in a window. */
    static final int MAX_FAILURES = 5;
    static final long WINDOW_MILLIS = TimeUnit.SECONDS.toMillis(60);

    private final Map<String, Deque<Long>> failures = new HashMap<>();

    /** True when the caller may try a password now. */
    public synchronized boolean allow(String key) {
        Deque<Long> attempts = failures.get(key);
        if (attempts == null) {
            return true;
        }
        prune(attempts, System.currentTimeMillis());
        if (attempts.isEmpty()) {
            failures.remove(key);
            return true;
        }
        return attempts.size() < MAX_FAILURES;
    }

    public synchronized void recordFailure(String key) {
        long now = System.currentTimeMillis();
        Deque<Long> attempts = failures.computeIfAbsent(key, k -> new ArrayDeque<>());
        prune(attempts, now);
        attempts.addLast(now);
    }

    /** Seconds until the oldest failure leaves the window, or 0 when not blocked. */
    public synchronized long retryAfterSeconds(String key) {
        Deque<Long> attempts = failures.get(key);
        if (attempts == null || attempts.size() < MAX_FAILURES) {
            return 0;
        }
        long now = System.currentTimeMillis();
        prune(attempts, now);
        Long oldest = attempts.peekFirst();
        if (oldest == null) {
            return 0;
        }
        return Math.max(1, (WINDOW_MILLIS - (now - oldest) + 999) / 1000);
    }

    public synchronized void reset(String key) {
        failures.remove(key);
    }

    private static void prune(Deque<Long> attempts, long now) {
        while (!attempts.isEmpty() && now - attempts.peekFirst() >= WINDOW_MILLIS) {
            attempts.removeFirst();
        }
    }
}

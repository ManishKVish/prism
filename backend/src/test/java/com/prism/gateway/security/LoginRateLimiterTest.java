package com.prism.gateway.security;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class LoginRateLimiterTest {

    @Test
    void fiveFailuresAreAllowedAndTheSixthIsBlocked() {
        LoginRateLimiter limiter = new LoginRateLimiter();
        String key = "admin|127.0.0.1";

        for (int i = 0; i < LoginRateLimiter.MAX_FAILURES; i++) {
            assertThat(limiter.allow(key)).as("attempt %s", i + 1).isTrue();
            limiter.recordFailure(key);
        }

        assertThat(limiter.allow(key)).isFalse();
        assertThat(limiter.retryAfterSeconds(key)).isBetween(1L, 60L);
    }

    @Test
    void aSuccessClearsTheCount() {
        LoginRateLimiter limiter = new LoginRateLimiter();
        String key = "viewer|127.0.0.1";
        for (int i = 0; i < LoginRateLimiter.MAX_FAILURES; i++) {
            limiter.recordFailure(key);
        }

        limiter.reset(key);

        assertThat(limiter.allow(key)).isTrue();
        assertThat(limiter.retryAfterSeconds(key)).isZero();
    }

    @Test
    void oneCallerDoesNotBlockAnother() {
        LoginRateLimiter limiter = new LoginRateLimiter();
        for (int i = 0; i < LoginRateLimiter.MAX_FAILURES; i++) {
            limiter.recordFailure("admin|10.0.0.1");
        }

        assertThat(limiter.allow("admin|10.0.0.2")).isTrue();
        assertThat(limiter.allow("analyst|10.0.0.1")).isTrue();
    }
}

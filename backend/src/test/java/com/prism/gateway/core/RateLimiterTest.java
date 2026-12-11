package com.prism.gateway.core;

import org.junit.jupiter.api.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class RateLimiterTest {

    @Test
    void concurrentBurstNeverOverAdmits() throws Exception {
        RateLimiter limiter = new RateLimiter();
        int limit = 10;
        int threads = 20;
        int perThread = 5;

        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threads);
        AtomicInteger admitted = new AtomicInteger();

        for (int i = 0; i < threads; i++) {
            pool.submit(() -> {
                try {
                    start.await();
                    for (int j = 0; j < perThread; j++) {
                        if (limiter.tryAcquire("prism-sk-free-7g8h9i", limit, 100000, 10).allowed()) {
                            admitted.incrementAndGet();
                        }
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    done.countDown();
                }
            });
        }
        start.countDown();
        assertThat(done.await(10, TimeUnit.SECONDS)).isTrue();
        pool.shutdownNow();

        assertThat(admitted.get()).isEqualTo(limit);
    }

    @Test
    void tokenBudgetRejectsWhenWindowIsFull() {
        RateLimiter limiter = new RateLimiter();
        assertThat(limiter.tryAcquire("k", 100, 100, 60).allowed()).isTrue();
        assertThat(limiter.tryAcquire("k", 100, 100, 60).allowed()).isFalse();
    }
}

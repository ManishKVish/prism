package com.prism.gateway.provider;

import org.junit.jupiter.api.Test;
import reactor.core.Disposable;

import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Checks the handover between the subscription and the reader. The dispose runs
 * on its own thread, so each check waits on a latch instead of sleeping.
 */
class SpringAiLineSourceTest {

    /** Counts disposals; the reactor API has no runnable-to-Disposable helper here. */
    private record CountingDisposable(AtomicInteger calls, CountDownLatch latch) implements Disposable {
        @Override
        public void dispose() {
            calls.incrementAndGet();
            latch.countDown();
        }

        @Override
        public boolean isDisposed() {
            return calls.get() > 0;
        }
    }

    private static SpringAiLineSource source() {
        return new SpringAiLineSource(Duration.ofMillis(100));
    }

    private static CountingDisposable disposable(AtomicInteger calls, CountDownLatch latch) {
        return new CountingDisposable(calls, latch);
    }

    @Test
    void closeDisposesTheSubscription() throws InterruptedException {
        SpringAiLineSource source = source();
        CountDownLatch disposed = new CountDownLatch(1);
        source.bind(disposable(new AtomicInteger(), disposed));

        source.close();

        assertTrue(disposed.await(2, TimeUnit.SECONDS), "close() must dispose the subscription");
    }

    @Test
    void bindAfterCloseDisposesAtOnce() throws InterruptedException {
        SpringAiLineSource source = source();
        source.close();

        CountDownLatch disposed = new CountDownLatch(1);
        source.bind(disposable(new AtomicInteger(), disposed));

        assertTrue(disposed.await(2, TimeUnit.SECONDS),
                "a subscription bound after close() must not stay alive");
    }

    @Test
    void closeDisposesOnlyOnceAndDropsQueuedLines() throws IOException {
        SpringAiLineSource source = source();
        AtomicInteger disposes = new AtomicInteger();
        source.bind(disposable(disposes, new CountDownLatch(1)));

        source.offer("data: first");
        source.offer("data: second");
        source.close();
        source.close();
        source.offer("data: after close");

        // The queued lines are gone and nothing new arrives, so the reader times out.
        assertThatThrownBy(source::nextLine)
                .isInstanceOf(IOException.class)
                .hasMessageContaining("timed out");
        assertThat(disposes.get()).isEqualTo(1);
    }
}

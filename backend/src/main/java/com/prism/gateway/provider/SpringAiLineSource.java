package com.prism.gateway.provider;

import reactor.core.Disposable;

import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Adapts a reactive Spring AI stream to the line-by-line pull the gateway uses.
 * The subscription runs on its own thread and pushes lines into a queue; the
 * request thread takes them one at a time.
 *
 * <p>{@link #awaitFirst} blocks until the stream produces its first line or
 * fails. That is what lets the gateway fail over to another provider before it
 * has sent a 200 or any bytes to the client.
 *
 * <p>Reactor's {@code timeout} only guards the time between signals, and a
 * blocked HTTP body read stops it from firing. So {@link #nextLine} also applies
 * the deadline itself: a provider that goes quiet is reported, never waited on
 * forever.
 */
final class SpringAiLineSource implements LineSource {

    private static final Object END = new Object();

    private record Failure(RuntimeException error) {
    }

    private final LinkedBlockingQueue<Object> queue = new LinkedBlockingQueue<>();
    private final AtomicBoolean closed = new AtomicBoolean();
    private final long lineTimeoutMs;
    /** Guards {@link #subscription} against a bind that races a close. */
    private final Object subscriptionLock = new Object();
    private Disposable subscription;
    private String pending;

    SpringAiLineSource(Duration lineTimeout) {
        this.lineTimeoutMs = Math.max(1, lineTimeout.toMillis());
    }

    /**
     * Hands the subscription over. It must be disposed at once when a close
     * already happened, and close() must see it when the bind wins the race.
     * Both directions are decided under one lock, so no subscription is lost.
     */
    void bind(Disposable newSubscription) {
        boolean belongsToClosedStream;
        synchronized (subscriptionLock) {
            belongsToClosedStream = closed.get();
            if (!belongsToClosedStream) {
                subscription = newSubscription;
            }
        }
        if (belongsToClosedStream) {
            disposeInBackground(newSubscription);
        }
    }

    void offer(String line) {
        if (!closed.get()) {
            queue.add(line);
        }
    }

    void fail(RuntimeException error) {
        if (!closed.get()) {
            queue.add(new Failure(error));
        }
    }

    void complete() {
        if (!closed.get()) {
            queue.add(END);
        }
    }

    /**
     * Waits for the first line so an early upstream error can still be turned
     * into a failover. A timeout here means the provider never started.
     */
    void awaitFirst(Duration timeout) {
        Object item;
        try {
            item = queue.poll(timeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            close();
            throw new UpstreamException(504, true, "Interrupted while waiting for the provider", e);
        }
        if (item == null) {
            close();
            throw new UpstreamException(504, true, "Provider did not start streaming in time");
        }
        if (item instanceof Failure failure) {
            close();
            throw failure.error();
        }
        if (item instanceof String line) {
            pending = line;
        }
    }

    @Override
    public String nextLine() throws IOException {
        if (pending != null) {
            String line = pending;
            pending = null;
            return line;
        }
        Object item;
        try {
            item = queue.poll(lineTimeoutMs, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted while reading the provider stream", e);
        }
        if (item == null) {
            close();
            throw new IOException("Provider stream timed out after " + lineTimeoutMs + " ms",
                    new UpstreamException(504, true,
                            "Provider stopped sending data for " + lineTimeoutMs + " ms"));
        }
        if (item == END) {
            return null;
        }
        if (item instanceof Failure failure) {
            throw new IOException(failure.error().getMessage(), failure.error());
        }
        return (String) item;
    }

    /**
     * Never blocks. Cancelling a subscription whose HTTP body read is stuck can
     * itself block until the read returns, so the dispose runs on its own thread.
     */
    @Override
    public void close() {
        boolean first = closed.compareAndSet(false, true);
        queue.clear();
        if (!first) {
            return;
        }
        Disposable toDispose;
        synchronized (subscriptionLock) {
            toDispose = subscription;
            subscription = null;
        }
        if (toDispose != null) {
            disposeInBackground(toDispose);
        }
    }

    private static void disposeInBackground(Disposable subscription) {
        Thread.ofVirtual().name("prism-stream-dispose").start(subscription::dispose);
    }
}

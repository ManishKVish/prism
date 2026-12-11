package com.prism.gateway.provider;

import java.time.Duration;

/** The seam that lets mock providers and real providers be swapped freely. */
public interface ProviderAdapter {

    String name();

    /** Non-streaming completion. Throws {@link UpstreamException} on any failure. */
    CompletionResult complete(UpstreamCall call, Duration timeout);

    /** Streaming completion. Throws {@link UpstreamException} before the first byte on failure. */
    LineSource openStream(UpstreamCall call, Duration timeout);
}

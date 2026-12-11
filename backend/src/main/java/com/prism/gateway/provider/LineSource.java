package com.prism.gateway.provider;

import java.io.IOException;

/**
 * A stream of raw SSE lines from an upstream. The gateway only needs "give me
 * the next line", so both the plain HTTP adapter and the Spring AI adapter can
 * satisfy it however they like.
 */
public interface LineSource extends AutoCloseable {

    /** The next line, or null at end of stream. Throws when the stream breaks. */
    String nextLine() throws IOException;

    @Override
    void close();
}

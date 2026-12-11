package com.prism.gateway.provider;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

/**
 * An open upstream SSE stream. Lines are read as they arrive so the gateway can
 * forward them without buffering the whole completion.
 */
public final class UpstreamStream implements LineSource {

    private final BufferedReader reader;

    public UpstreamStream(InputStream input) {
        // Closing the reader closes the response body it wraps.
        this.reader = new BufferedReader(new InputStreamReader(input, StandardCharsets.UTF_8));
    }

    @Override
    public String nextLine() throws IOException {
        return reader.readLine();
    }

    @Override
    public void close() {
        try {
            reader.close();
        } catch (IOException ignored) {
            // closing a broken upstream stream is not an error
        }
    }
}

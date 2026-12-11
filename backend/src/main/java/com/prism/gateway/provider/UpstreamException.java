package com.prism.gateway.provider;

/** A failure from an upstream provider. Transient failures are retried and failed over. */
public class UpstreamException extends RuntimeException {

    private final int status;
    private final boolean transientFailure;

    public UpstreamException(int status, boolean transientFailure, String message, Throwable cause) {
        super(message, cause);
        this.status = status;
        this.transientFailure = transientFailure;
    }

    public UpstreamException(int status, boolean transientFailure, String message) {
        this(status, transientFailure, message, null);
    }

    public int status() {
        return status;
    }

    public boolean isTransient() {
        return transientFailure;
    }
}

package com.prism.gateway.provider;

public record CompletionResult(
        String id,
        String content,
        int promptTokens,
        int completionTokens,
        long upstreamLatencyMs) {
}

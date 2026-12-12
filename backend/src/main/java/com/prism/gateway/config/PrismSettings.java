package com.prism.gateway.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.nio.file.Files;
import java.nio.file.Path;

/** Runtime settings taken from application.yml, with env overrides. */
@Component
public class PrismSettings {

    private final Path dataDir;
    private final String adminToken;
    private final String jwtSecret;
    private final long jwtTtlMinutes;
    private final long upstreamTimeoutMs;
    private final long connectTimeoutMs;
    private final int retryMaxAttempts;
    private final long retryInitialBackoffMs;
    private final int cacheTtlHours;
    private final int cacheMaxEntriesPerKey;
    private final boolean cacheEmbeddingEnabled;
    private final String cacheEmbeddingProvider;
    private final String cacheEmbeddingModel;
    private final int cacheEmbeddingDimensions;
    private final double cacheEmbeddingThreshold;
    private final long cacheEmbeddingTimeoutMs;
    private final boolean strictModelProviders;

    public PrismSettings(
            @Value("${prism.data-dir}") String dataDir,
            @Value("${prism.admin-token}") String adminToken,
            @Value("${prism.jwt-secret}") String jwtSecret,
            @Value("${prism.jwt-ttl-minutes}") long jwtTtlMinutes,
            @Value("${prism.upstream-timeout-ms}") long upstreamTimeoutMs,
            @Value("${prism.connect-timeout-ms}") long connectTimeoutMs,
            @Value("${prism.retry.max-attempts}") int retryMaxAttempts,
            @Value("${prism.retry.initial-backoff-ms}") long retryInitialBackoffMs,
            @Value("${prism.cache.ttl-hours}") int cacheTtlHours,
            @Value("${prism.cache.max-entries-per-key}") int cacheMaxEntriesPerKey,
            @Value("${prism.cache.embedding.enabled:false}") boolean cacheEmbeddingEnabled,
            @Value("${prism.cache.embedding.provider:openrouter}") String cacheEmbeddingProvider,
            @Value("${prism.cache.embedding.model:openai/text-embedding-3-small}") String cacheEmbeddingModel,
            @Value("${prism.cache.embedding.dimensions:1536}") int cacheEmbeddingDimensions,
            @Value("${prism.cache.embedding.threshold:0.79}") double cacheEmbeddingThreshold,
            @Value("${prism.cache.embedding.timeout-ms:2500}") long cacheEmbeddingTimeoutMs,
            @Value("${prism.strict-model-providers:true}") boolean strictModelProviders) {
        this.dataDir = Path.of(dataDir).toAbsolutePath().normalize();
        this.adminToken = adminToken;
        this.jwtSecret = jwtSecret;
        this.jwtTtlMinutes = jwtTtlMinutes;
        this.upstreamTimeoutMs = upstreamTimeoutMs;
        this.connectTimeoutMs = connectTimeoutMs;
        this.retryMaxAttempts = retryMaxAttempts;
        this.retryInitialBackoffMs = retryInitialBackoffMs;
        this.cacheTtlHours = cacheTtlHours;
        this.cacheMaxEntriesPerKey = cacheMaxEntriesPerKey;
        this.cacheEmbeddingEnabled = cacheEmbeddingEnabled;
        this.cacheEmbeddingProvider = cacheEmbeddingProvider;
        this.cacheEmbeddingModel = cacheEmbeddingModel;
        this.cacheEmbeddingDimensions = cacheEmbeddingDimensions;
        this.cacheEmbeddingThreshold = cacheEmbeddingThreshold;
        this.cacheEmbeddingTimeoutMs = cacheEmbeddingTimeoutMs;
        this.strictModelProviders = strictModelProviders;
    }

    public Path dataDir() {
        return dataDir;
    }

    /**
     * A seed file, taken from {@code data/local/} when that copy exists. The
     * repository holds templates without credentials; the local copies made by
     * scripts/make_demo_secrets.py hold the working values and are gitignored.
     */
    public Path seedFile(String name) {
        Path local = dataDir.resolve("local").resolve(name);
        return Files.isRegularFile(local) ? local : dataDir.resolve(name);
    }

    public String adminToken() {
        return adminToken;
    }

    public String jwtSecret() {
        return jwtSecret;
    }

    public long jwtTtlMinutes() {
        return jwtTtlMinutes;
    }

    public long upstreamTimeoutMs() {
        return upstreamTimeoutMs;
    }

    public long connectTimeoutMs() {
        return connectTimeoutMs;
    }

    public int retryMaxAttempts() {
        return retryMaxAttempts;
    }

    public long retryInitialBackoffMs() {
        return retryInitialBackoffMs;
    }

    public int cacheTtlHours() {
        return cacheTtlHours;
    }

    public int cacheMaxEntriesPerKey() {
        return cacheMaxEntriesPerKey;
    }

    /**
     * True: the response cache matches with a real embedding model instead of
     * the built-in word matcher. Off by default; off also when no key is set.
     */
    public boolean cacheEmbeddingEnabled() {
        return cacheEmbeddingEnabled;
    }

    /** Provider entry that serves the embedding model, by default openrouter. */
    public String cacheEmbeddingProvider() {
        return cacheEmbeddingProvider;
    }

    /** Exact provider model id, for example {@code openai/text-embedding-3-small}. */
    public String cacheEmbeddingModel() {
        return cacheEmbeddingModel;
    }

    public int cacheEmbeddingDimensions() {
        return cacheEmbeddingDimensions;
    }

    /**
     * Cosine limit for the embedding matcher. It is separate from the per-key
     * {@code similarity_threshold} because embedding scores sit in a different
     * range: 0.79 was picked from measured pairs, where true rewording scored
     * 0.81 and a different question scored 0.77.
     */
    public double cacheEmbeddingThreshold() {
        return cacheEmbeddingThreshold;
    }

    public long cacheEmbeddingTimeoutMs() {
        return cacheEmbeddingTimeoutMs;
    }

    /** True: a model with no registered provider stops the start. Default true. */
    public boolean strictModelProviders() {
        return strictModelProviders;
    }
}

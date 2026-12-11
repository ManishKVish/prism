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

    /** True: a model with no registered provider stops the start. Default true. */
    public boolean strictModelProviders() {
        return strictModelProviders;
    }
}

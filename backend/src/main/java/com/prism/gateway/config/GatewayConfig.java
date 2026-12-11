package com.prism.gateway.config;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/**
 * Immutable view of the provided seed data: the price table, the provider
 * registry, the alias/fallback chains, and the degradation policy. Loaded once
 * at startup.
 */
public record GatewayConfig(
        Map<String, ModelPrice> prices,
        Map<String, ProviderConfig> providers,
        Map<String, AliasRoute> aliases,
        Map<String, String> difficultyRoutes,
        Degradation degradation) {

    /** Convenience constructor with the default policy: 50% errors over 60 s. */
    public GatewayConfig(Map<String, ModelPrice> prices, Map<String, ProviderConfig> providers,
                         Map<String, AliasRoute> aliases, Map<String, String> difficultyRoutes) {
        this(prices, providers, aliases, difficultyRoutes, Degradation.DEFAULT);
    }

    /**
     * When a provider counts as degraded. Traffic is only skipped once the
     * provider has enough samples in the window, so one failure cannot remove a
     * provider from rotation.
     */
    public record Degradation(double errorRateThreshold, int windowSeconds) {
        public static final Degradation DEFAULT = new Degradation(0.5, 60);
    }

    public record ModelPrice(BigDecimal inputPer1m, BigDecimal outputPer1m) {
    }

    /**
     * One upstream. {@code apiKeyEnv} names the environment variable the key
     * comes from; {@code apiKey} holds the resolved value and is blank when the
     * variable is missing. {@code models} lists the exact model ids the provider
     * serves, which is how names such as {@code openai/gpt-5-mini} are routed.
     * {@code adapter} is {@code http} or {@code spring-ai}.
     */
    public record ProviderConfig(
            String name,
            String baseUrl,
            String apiKey,
            String apiKeyEnv,
            List<String> models,
            String adapter) {

        public boolean serves(String model) {
            return models.contains(model);
        }
    }

    /** An ordered model chain. The head is the primary, the tail the fallbacks. */
    public record AliasRoute(String primary, List<String> fallbacks) {
        public List<String> chain() {
            var chain = new java.util.ArrayList<String>(1 + fallbacks.size());
            chain.add(primary);
            chain.addAll(fallbacks);
            return List.copyOf(chain);
        }
    }

    public AliasRoute alias(String name) {
        return aliases.get(name);
    }
}

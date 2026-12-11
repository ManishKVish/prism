package com.prism.gateway.startup;

import com.prism.gateway.config.GatewayConfig;
import com.prism.gateway.core.AliasRouter;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Finds models that a stored key allows but that no registered provider can
 * serve. The gateway drops a provider without its key (openrouter without
 * OPENROUTER_API_KEY), so a request for such a model would fail later, one
 * request at a time, instead of at startup.
 *
 * <p>Pure logic: it takes the stored allowlists, the loaded config, the set of
 * registered providers and the router's provider mapping, and returns the gaps.
 */
public final class ModelCoverage {

    /** One stored key: the checks care about identity, team and its allowlist. */
    public record AllowedKey(String virtualKey, String team, String allowlist) {
    }

    /**
     * One allowlisted model that nothing can serve. {@code allowed} is the entry
     * as written on the key ("cloud"), {@code model} the upstream id it expands
     * to ("openai/gpt-5-mini"). {@code provider} is null when no provider owns it.
     */
    public record Gap(String virtualKey, String team, String allowed, String model,
                      String provider, String apiKeyEnv) {

        public String describe() {
            String named = allowed.equals(model) ? "model '" + allowed + "'"
                    : "model '" + allowed + "' (" + model + ")";
            if (provider == null) {
                return named + " has no alias, price entry or provider in data/gateway_config.sample.json";
            }
            String suffix = apiKeyEnv == null || apiKeyEnv.isBlank()
                    ? ""
                    : " (" + apiKeyEnv + " is not set)";
            return named + " -> provider '" + provider + "' is not registered" + suffix;
        }
    }

    private ModelCoverage() {
    }

    public static List<Gap> gaps(List<AllowedKey> keys, GatewayConfig config,
                                Set<String> registered, AliasRouter router) {
        List<Gap> out = new ArrayList<>();
        Set<String> reported = new LinkedHashSet<>();
        for (AllowedKey key : keys) {
            if (key.allowlist() == null) {
                continue;
            }
            for (String raw : key.allowlist().split(",")) {
                String allowed = raw.trim();
                if (allowed.isEmpty()) {
                    continue;
                }
                // An alias needs every model in its chain, because a missing
                // provider silently removes one step of the failover chain.
                for (String model : targetsFor(allowed, config)) {
                    Optional<String> provider = router.providerFor(model);
                    if (provider.isPresent() && registered.contains(provider.get())) {
                        continue;
                    }
                    if (!reported.add(key.virtualKey() + "|" + model)) {
                        continue;
                    }
                    String name = provider.orElse(null);
                    out.add(new Gap(key.virtualKey(), key.team(), allowed, model, name,
                            name == null ? null : envFor(name, config)));
                }
            }
        }
        return out;
    }

    private static List<String> targetsFor(String allowed, GatewayConfig config) {
        GatewayConfig.AliasRoute route = config.alias(allowed);
        if (route != null) {
            return route.chain();
        }
        if ("auto".equals(allowed)) {
            List<String> targets = new ArrayList<>();
            for (String alias : config.difficultyRoutes().values()) {
                GatewayConfig.AliasRoute tier = config.alias(alias);
                if (tier == null) {
                    targets.add(alias);
                } else {
                    targets.addAll(tier.chain());
                }
            }
            return targets.isEmpty() ? List.of(allowed) : targets;
        }
        return List.of(allowed);
    }

    private static String envFor(String providerName, GatewayConfig config) {
        GatewayConfig.ProviderConfig provider = config.providers().get(providerName);
        return provider == null ? null : provider.apiKeyEnv();
    }
}

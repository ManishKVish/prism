package com.prism.gateway.core;

import com.prism.gateway.config.GatewayConfig;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Turns the caller's model string into an ordered provider/model chain.
 * Handles "fast"/"smart" aliases, the "auto" difficulty alias, and direct
 * model names.
 */
@Component
public class AliasRouter {

    public record ChainEntry(String provider, String model) {
    }

    public record Resolution(String tierAlias, List<ChainEntry> chain, String reason) {
        public ChainEntry primary() {
            return chain.getFirst();
        }
    }

    private final GatewayConfig config;
    private final DifficultyClassifier classifier;

    public AliasRouter(GatewayConfig config, DifficultyClassifier classifier) {
        this.config = config;
        this.classifier = classifier;
    }

    public Optional<Resolution> resolve(String requestedModel, String promptText) {
        if (requestedModel == null || requestedModel.isBlank()) {
            return Optional.empty();
        }
        if (config.aliases().containsKey(requestedModel)) {
            List<ChainEntry> chain = chainFor(requestedModel);
            return chain.isEmpty() ? Optional.empty()
                    : Optional.of(new Resolution(requestedModel, chain, "alias"));
        }
        if ("auto".equals(requestedModel)) {
            DifficultyClassifier.Classification classification = classifier.classify(promptText);
            String tierAlias = config.difficultyRoutes().get(classification.tier());
            if (tierAlias == null || !config.aliases().containsKey(tierAlias)) {
                return Optional.empty();
            }
            List<ChainEntry> chain = chainFor(tierAlias);
            if (chain.isEmpty()) {
                return Optional.empty();
            }
            return Optional.of(new Resolution(tierAlias, chain,
                    "auto -> " + classification.tier() + " (" + classification.reason() + ")"));
        }
        if (config.prices().containsKey(requestedModel)) {
            Optional<String> provider = providerFor(requestedModel);
            if (provider.isPresent()) {
                return Optional.of(new Resolution(requestedModel,
                        List.of(new ChainEntry(provider.get(), requestedModel)), "direct model"));
            }
        }
        return Optional.empty();
    }

    private List<ChainEntry> chainFor(String alias) {
        GatewayConfig.AliasRoute route = config.alias(alias);
        List<ChainEntry> chain = new ArrayList<>();
        for (String model : route.chain()) {
            providerFor(model).ifPresent(provider -> chain.add(new ChainEntry(provider, model)));
        }
        return List.copyOf(chain);
    }

    /**
     * The provider owns "<provider>-<tier>" models; fall back to a prefix match.
     * A provider that lists the exact model id ("openai/gpt-5-mini") wins first.
     */
    public Optional<String> providerFor(String model) {
        for (GatewayConfig.ProviderConfig provider : config.providers().values()) {
            if (provider.serves(model)) {
                return Optional.of(provider.name());
            }
        }
        String best = null;
        for (String provider : config.providers().keySet()) {
            if (model.equals(provider) || model.startsWith(provider + "-")) {
                if (best == null || provider.length() > best.length()) {
                    best = provider;
                }
            }
        }
        return Optional.ofNullable(best);
    }
}

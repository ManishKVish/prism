package com.prism.gateway.provider;

import com.prism.gateway.config.GatewayConfig;
import com.prism.gateway.config.PrismSettings;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/** Builds one adapter per configured provider and exposes them by name. */
@Component
public class ProviderRegistry {

    private static final Logger log = LoggerFactory.getLogger(ProviderRegistry.class);

    private final Map<String, ProviderAdapter> adapters = new LinkedHashMap<>();

    public ProviderRegistry(GatewayConfig config, PrismSettings settings, ObjectMapper mapper) {
        Duration connectTimeout = Duration.ofMillis(settings.connectTimeoutMs());
        Duration callTimeout = Duration.ofMillis(settings.upstreamTimeoutMs());
        for (GatewayConfig.ProviderConfig provider : config.providers().values()) {
            if (provider.apiKey() == null || provider.apiKey().isBlank()) {
                // A real provider without its key is not registered, so the demo
                // keeps working while the alias simply has no adapter behind it.
                log.warn("Provider {} is not registered: {} is not set",
                        provider.name(),
                        provider.apiKeyEnv() == null ? "its api key" : provider.apiKeyEnv());
                continue;
            }
            if ("spring-ai".equals(provider.adapter())) {
                adapters.put(provider.name(), new SpringAiOpenRouterAdapter(provider, mapper, callTimeout));
            } else {
                adapters.put(provider.name(), new OpenAiCompatibleAdapter(provider, mapper, connectTimeout));
            }
        }
        log.info("Provider adapters ready: {}", adapters.keySet());
    }

    public Optional<ProviderAdapter> adapter(String providerName) {
        return Optional.ofNullable(adapters.get(providerName));
    }

    /** Names of the providers that have an adapter, in config order. */
    public java.util.Set<String> registered() {
        return java.util.Collections.unmodifiableSet(new java.util.LinkedHashSet<>(adapters.keySet()));
    }
}

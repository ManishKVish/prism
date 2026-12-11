package com.prism.gateway.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Loads the provided capstone data files. The sample config may gain fields
 * later; anything unknown is ignored on purpose.
 *
 * <p>Provider keys are never stored in the config file when the entry names an
 * environment variable with {@code api_key_env}. That variable is read here and
 * the value stays in memory only.
 */
@Configuration
public class GatewayConfigLoader {

    private static final Logger log = LoggerFactory.getLogger(GatewayConfigLoader.class);

    @Bean
    GatewayConfig gatewayConfig(PrismSettings settings, ObjectMapper mapper, Environment environment)
            throws IOException {
        Path dataDir = settings.dataDir();
        Map<String, GatewayConfig.ModelPrice> prices =
                loadPrices(dataDir.resolve("model_pricing.json"), mapper);
        Map<String, Object> config = JsonSupport.readObject(
                dataDir.resolve("gateway_config.sample.json"), mapper);
        Map<String, GatewayConfig.ProviderConfig> providers = loadProviders(config, environment);
        Map<String, GatewayConfig.AliasRoute> aliases = loadAliases(config);
        Map<String, String> difficulty = loadDifficulty(config);
        GatewayConfig.Degradation degradation = loadDegradation(config);

        log.info("Loaded {} prices, {} providers, {} aliases, degradation {}% or p95 {}ms over {}s from {}",
                prices.size(), providers.size(), aliases.size(),
                degradation.errorRateThreshold() * 100, degradation.p95LatencyMs(),
                degradation.windowSeconds(), dataDir);
        return new GatewayConfig(prices, providers, aliases, difficulty, degradation);
    }

    /**
     * {\@code degradation}: the error-rate threshold, the p95 latency limit and
     * the window that routing uses.
     */
    private GatewayConfig.Degradation loadDegradation(Map<String, Object> config) {
        Map<String, Object> degradation = JsonSupport.asMap(config.get("degradation"));
        double threshold = JsonSupport.num(degradation.get("error_rate_threshold"),
                GatewayConfig.Degradation.DEFAULT.errorRateThreshold());
        int seconds = (int) JsonSupport.num(degradation.get("window_seconds"),
                GatewayConfig.Degradation.DEFAULT.windowSeconds());
        int p95 = (int) JsonSupport.num(degradation.get("p95_latency_ms"),
                GatewayConfig.Degradation.DEFAULT.p95LatencyMs());
        if (threshold <= 0 || threshold > 1) {
            threshold = GatewayConfig.Degradation.DEFAULT.errorRateThreshold();
        }
        if (p95 <= 0) {
            p95 = GatewayConfig.Degradation.DEFAULT.p95LatencyMs();
        }
        return new GatewayConfig.Degradation(threshold, seconds > 0 ? seconds : 60, p95);
    }

    private Map<String, GatewayConfig.ModelPrice> loadPrices(Path file, ObjectMapper mapper) throws IOException {
        Map<String, Object> root = JsonSupport.readObject(file, mapper);
        Map<String, GatewayConfig.ModelPrice> out = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : root.entrySet()) {
            if (entry.getKey().startsWith("_")) {
                continue;
            }
            Map<String, Object> price = JsonSupport.asMap(entry.getValue());
            out.put(entry.getKey(), new GatewayConfig.ModelPrice(
                    BigDecimal.valueOf(JsonSupport.num(price.get("input_per_1m"), 0)),
                    BigDecimal.valueOf(JsonSupport.num(price.get("output_per_1m"), 0))));
        }
        return out;
    }

    private Map<String, GatewayConfig.ProviderConfig> loadProviders(Map<String, Object> config,
                                                                   Environment environment) {
        Map<String, GatewayConfig.ProviderConfig> out = new LinkedHashMap<>();
        for (Object raw : JsonSupport.asList(config.get("providers"))) {
            Map<String, Object> provider = JsonSupport.asMap(raw);
            String name = JsonSupport.str(provider.get("name"));
            if (name == null || name.isBlank()) {
                continue;
            }
            String keyEnv = JsonSupport.str(provider.get("api_key_env"));
            String key = keyEnv != null && !keyEnv.isBlank()
                    ? environment.getProperty(keyEnv)
                    : JsonSupport.str(provider.get("api_key"));
            String adapter = JsonSupport.str(provider.get("adapter"));
            out.put(name, new GatewayConfig.ProviderConfig(
                    name,
                    JsonSupport.str(provider.get("base_url")),
                    key,
                    keyEnv,
                    JsonSupport.asStringList(provider.get("models")),
                    adapter == null || adapter.isBlank() ? "http" : adapter));
        }
        return out;
    }

    private Map<String, GatewayConfig.AliasRoute> loadAliases(Map<String, Object> config) {
        Map<String, Object> aliasesNode = JsonSupport.asMap(config.get("model_aliases"));
        Map<String, GatewayConfig.AliasRoute> out = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : aliasesNode.entrySet()) {
            Map<String, Object> route = JsonSupport.asMap(entry.getValue());
            String primary = JsonSupport.str(route.get("primary"));
            if (primary == null) {
                continue; // difficulty-routed alias such as "auto"
            }
            List<String> fallbacks = JsonSupport.asStringList(route.get("fallbacks"));
            out.put(entry.getKey(), new GatewayConfig.AliasRoute(primary, fallbacks));
        }
        return out;
    }

    private Map<String, String> loadDifficulty(Map<String, Object> config) {
        Map<String, Object> auto = JsonSupport.asMap(
                JsonSupport.asMap(config.get("model_aliases")).get("auto"));
        Map<String, Object> routes = JsonSupport.asMap(auto.get("route_by_difficulty"));
        Map<String, String> out = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : routes.entrySet()) {
            out.put(entry.getKey(), JsonSupport.str(entry.getValue()));
        }
        return out;
    }
}

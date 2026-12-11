package com.prism.gateway.core;

import com.prism.gateway.config.GatewayConfig;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class AliasRouterTest {

    private final GatewayConfig config = buildConfig();
    private final AliasRouter router = new AliasRouter(config, new DifficultyClassifier());

    private static GatewayConfig.ProviderConfig provider(String name, String baseUrl, String... models) {
        return new GatewayConfig.ProviderConfig(name, baseUrl, "k", null, List.of(models), "http");
    }

    private static GatewayConfig buildConfig() {
        Map<String, GatewayConfig.ModelPrice> prices = new LinkedHashMap<>();
        for (String model : List.of("alpha-small", "alpha-large", "beta-small", "beta-large",
                "openai/gpt-5-mini", "openai/gpt-4.1-nano")) {
            prices.put(model, new GatewayConfig.ModelPrice(new BigDecimal("0.15"), new BigDecimal("0.60")));
        }
        Map<String, GatewayConfig.ProviderConfig> providers = new LinkedHashMap<>();
        providers.put("alpha", provider("alpha", "http://localhost:9001/v1"));
        providers.put("beta", provider("beta", "http://localhost:9002/v1"));
        providers.put("openrouter", provider("openrouter", "https://openrouter.ai/api/v1",
                "openai/gpt-5-mini", "openai/gpt-4.1-nano"));
        Map<String, GatewayConfig.AliasRoute> aliases = new LinkedHashMap<>();
        aliases.put("fast", new GatewayConfig.AliasRoute("alpha-small", List.of("beta-small")));
        aliases.put("smart", new GatewayConfig.AliasRoute("alpha-large", List.of("beta-large")));
        aliases.put("cloud", new GatewayConfig.AliasRoute("openai/gpt-5-mini", List.of("openai/gpt-4.1-nano")));
        return new GatewayConfig(prices, providers, aliases, Map.of("simple", "fast", "complex", "smart"));
    }

    @Test
    void fastAliasResolvesToPrimaryThenFallback() {
        var resolution = router.resolve("fast", "hello").orElseThrow();
        assertThat(resolution.chain()).containsExactly(
                new AliasRouter.ChainEntry("alpha", "alpha-small"),
                new AliasRouter.ChainEntry("beta", "beta-small"));
    }

    @Test
    void autoRoutesShortHardPromptToSmart() {
        var resolution = router.resolve("auto", "Prove that the square root of 2 is irrational.").orElseThrow();
        assertThat(resolution.primary().model()).isEqualTo("alpha-large");
        assertThat(resolution.reason()).contains("auto -> complex");
    }

    @Test
    void autoRoutesLongTrivialPromptToFast() {
        String roster = "Here is our on-call roster: Monday - Priya, Tuesday - Chen, Wednesday - Amara, "
                + "Thursday - Diego, Friday - Fatima, Saturday - Lukas, Sunday - Mei. Who is on call this Thursday?";
        var resolution = router.resolve("auto", roster).orElseThrow();
        assertThat(resolution.primary().model()).isEqualTo("alpha-small");
    }

    @Test
    void cloudAliasRoutesToTheRealProviderByExactModelId() {
        var resolution = router.resolve("cloud", "hello").orElseThrow();
        assertThat(resolution.chain()).containsExactly(
                new AliasRouter.ChainEntry("openrouter", "openai/gpt-5-mini"),
                new AliasRouter.ChainEntry("openrouter", "openai/gpt-4.1-nano"));
    }

    @Test
    void explicitRealModelIdResolvesDirectly() {
        var resolution = router.resolve("openai/gpt-4.1-nano", "hello").orElseThrow();
        assertThat(resolution.primary()).isEqualTo(new AliasRouter.ChainEntry("openrouter", "openai/gpt-4.1-nano"));
    }

    @Test
    void aliasWithNoUsableProviderDoesNotResolve() {
        Map<String, GatewayConfig.AliasRoute> aliases = new LinkedHashMap<>();
        aliases.put("ghost", new GatewayConfig.AliasRoute("nobody-owns-this", List.of()));
        AliasRouter lonely = new AliasRouter(
                new GatewayConfig(config.prices(), config.providers(), aliases, config.difficultyRoutes()),
                new DifficultyClassifier());

        assertThat(lonely.resolve("ghost", "hello")).isEmpty();
    }

    @Test
    void unknownModelDoesNotResolve() {
        assertThat(router.resolve("no-such-model-xyz", "hello")).isEmpty();
    }
}

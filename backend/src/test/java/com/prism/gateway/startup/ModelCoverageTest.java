package com.prism.gateway.startup;

import com.prism.gateway.config.GatewayConfig;
import com.prism.gateway.core.AliasRouter;
import com.prism.gateway.core.DifficultyClassifier;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class ModelCoverageTest {

    private final GatewayConfig config = buildConfig();
    private final AliasRouter router = new AliasRouter(config, new DifficultyClassifier());

    private static GatewayConfig.ProviderConfig provider(String name, String apiKeyEnv, String... models) {
        return new GatewayConfig.ProviderConfig(
                name, "http://localhost/" + name, "k", apiKeyEnv, List.of(models), "http");
    }

    private static GatewayConfig buildConfig() {
        Map<String, GatewayConfig.ProviderConfig> providers = new LinkedHashMap<>();
        providers.put("alpha", provider("alpha", null));
        providers.put("beta", provider("beta", null));
        providers.put("openrouter", provider("openrouter", "OPENROUTER_API_KEY",
                "openai/gpt-5-mini", "openai/gpt-5", "openai/gpt-4.1-nano"));

        Map<String, GatewayConfig.AliasRoute> aliases = new LinkedHashMap<>();
        aliases.put("fast", new GatewayConfig.AliasRoute("alpha-small", List.of("beta-small")));
        aliases.put("smart", new GatewayConfig.AliasRoute("alpha-large", List.of("beta-large")));
        aliases.put("cloud", new GatewayConfig.AliasRoute("openai/gpt-5-mini", List.of("openai/gpt-4.1-nano")));
        aliases.put("cloud-smart", new GatewayConfig.AliasRoute("openai/gpt-5", List.of("openai/gpt-5-mini")));

        return new GatewayConfig(Map.of(), providers, aliases,
                Map.of("simple", "fast", "complex", "smart"));
    }

    private List<ModelCoverage.Gap> gaps(String allowlist, Set<String> registered) {
        return ModelCoverage.gaps(
                List.of(new ModelCoverage.AllowedKey("prism-sk-research-4d5e6f", "research", allowlist)),
                config, registered, router);
    }

    @Test
    void cloudWithoutTheOpenRouterKeyIsReportedWithTheEnvVar() {
        var found = gaps("fast,smart,auto,cloud,cloud-smart", Set.of("alpha", "beta"));

        assertThat(found).extracting(ModelCoverage.Gap::model)
                .containsExactly("openai/gpt-5-mini", "openai/gpt-4.1-nano", "openai/gpt-5");
        assertThat(found).allSatisfy(gap -> {
            assertThat(gap.provider()).isEqualTo("openrouter");
            assertThat(gap.apiKeyEnv()).isEqualTo("OPENROUTER_API_KEY");
        });
        assertThat(found.getFirst().describe()).contains("OPENROUTER_API_KEY is not set");
    }

    @Test
    void aRegisteredOpenRouterLeavesNoGaps() {
        assertThat(gaps("fast,smart,auto,cloud,cloud-smart",
                Set.of("alpha", "beta", "openrouter"))).isEmpty();
    }

    @Test
    void aMissingFallbackProviderIsReported() {
        var found = gaps("fast", Set.of("alpha"));

        assertThat(found).extracting(ModelCoverage.Gap::model).containsExactly("beta-small");
        assertThat(found.getFirst().provider()).isEqualTo("beta");
    }

    @Test
    void autoNeedsBothTiers() {
        var found = gaps("auto", Set.of("alpha"));

        assertThat(found).extracting(ModelCoverage.Gap::model)
                .containsExactlyInAnyOrder("beta-small", "beta-large");
    }

    @Test
    void aModelWithNoProviderIsReported() {
        var found = gaps("ghost", Set.of("alpha", "beta", "openrouter"));

        assertThat(found).hasSize(1);
        assertThat(found.getFirst().provider()).isNull();
        assertThat(found.getFirst().describe()).contains("no alias, price entry or provider");
    }

    @Test
    void anEmptyAllowlistHasNoGaps() {
        assertThat(gaps("", Set.of())).isEmpty();
    }
}

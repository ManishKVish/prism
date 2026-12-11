package com.prism.gateway.startup;

import com.prism.gateway.config.GatewayConfig;
import com.prism.gateway.config.PrismSettings;
import com.prism.gateway.core.AliasRouter;
import com.prism.gateway.domain.VirtualKeyEntity;
import com.prism.gateway.domain.VirtualKeyRepository;
import com.prism.gateway.provider.ProviderRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Set;

/**
 * Last startup step: refuse to run when a stored key allows a model whose
 * provider is not registered. This is what stops a start without
 * OPENROUTER_API_KEY from silently leaving {@code cloud} broken.
 *
 * <p>It runs after the seeders ({@link Order} 100 against their 10 and 20) so it
 * sees the keys that were just written. Set {@code PRISM_STRICT_MODEL_PROVIDERS=false}
 * to log the problem and keep starting, which is useful for a mocks-only session.
 */
@Component
@Order(100)
public class ModelCoverageCheck implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(ModelCoverageCheck.class);

    private final VirtualKeyRepository keys;
    private final GatewayConfig config;
    private final ProviderRegistry providers;
    private final AliasRouter router;
    private final PrismSettings settings;

    public ModelCoverageCheck(VirtualKeyRepository keys, GatewayConfig config,
                              ProviderRegistry providers, AliasRouter router, PrismSettings settings) {
        this.keys = keys;
        this.config = config;
        this.providers = providers;
        this.router = router;
        this.settings = settings;
    }

    @Override
    public void run(ApplicationArguments args) {
        List<ModelCoverage.AllowedKey> stored = keys.findAll().stream()
                .filter(key -> "active".equals(key.getStatus()))
                .map(key -> new ModelCoverage.AllowedKey(
                        key.getVirtualKey(), key.getTeam(), key.getModelAllowlist()))
                .toList();
        Set<String> registered = providers.registered();

        List<ModelCoverage.Gap> gaps = ModelCoverage.gaps(stored, config, registered, router);
        if (gaps.isEmpty()) {
            log.info("Model check passed: every allowlisted model has a registered provider {}",
                    registered);
            return;
        }

        StringBuilder report = new StringBuilder()
                .append("Refusing to start: ")
                .append(gaps.size())
                .append(gaps.size() == 1
                        ? " allowlisted model has no registered provider."
                        : " allowlisted models have no registered provider.");
        for (ModelCoverage.Gap gap : gaps) {
            report.append("\n  ").append(gap.virtualKey()).append(" (")
                    .append(gap.team()).append("): ").append(gap.describe());
        }
        report.append("\nRegistered providers: ").append(registered)
                .append("\nFix: set the missing provider key (for example OPENROUTER_API_KEY), or remove the model")
                .append("\n     from the key's allowlist. Set PRISM_STRICT_MODEL_PROVIDERS=false to start anyway.");

        if (!settings.strictModelProviders()) {
            log.error("{}", report);
            return;
        }
        throw new IllegalStateException(report.toString());
    }
}

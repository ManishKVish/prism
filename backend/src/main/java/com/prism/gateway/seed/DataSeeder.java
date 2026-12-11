package com.prism.gateway.seed;

import com.prism.gateway.config.JsonSupport;
import com.prism.gateway.config.PrismSettings;
import com.prism.gateway.domain.VirtualKeyEntity;
import com.prism.gateway.domain.VirtualKeyRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.Map;

/**
 * Seeds tenants from data/seed_keys.json. Existing rows are left untouched so
 * local edits survive a restart; key values and aliases stay exactly as given.
 */
@Component
@Order(10)
public class DataSeeder implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(DataSeeder.class);

    private final VirtualKeyRepository keys;
    private final PrismSettings settings;
    private final ObjectMapper mapper;

    public DataSeeder(VirtualKeyRepository keys, PrismSettings settings, ObjectMapper mapper) {
        this.keys = keys;
        this.settings = settings;
        this.mapper = mapper;
    }

    @Override
    public void run(ApplicationArguments args) throws Exception {
        Path file = settings.seedFile("seed_keys.json");
        Map<String, Object> root = JsonSupport.readObject(file, mapper);
        int created = 0;
        int skipped = 0;
        for (Object raw : JsonSupport.asList(root.get("tenants"))) {
            Map<String, Object> tenant = JsonSupport.asMap(raw);
            String virtualKey = JsonSupport.str(tenant.get("virtual_key"));
            if (virtualKey == null || virtualKey.isBlank()) {
                skipped++;
                continue;
            }
            if (keys.existsById(virtualKey)) {
                continue;
            }
            Map<String, Object> limits = JsonSupport.asMap(tenant.get("rate_limit"));
            Map<String, Object> cache = JsonSupport.asMap(tenant.get("semantic_cache"));
            boolean cacheEnabled = Boolean.TRUE.equals(cache.get("enabled"));
            double threshold = JsonSupport.num(cache.get("similarity_threshold"), 0.92);
            keys.save(new VirtualKeyEntity(
                    virtualKey,
                    JsonSupport.str(tenant.get("team")),
                    BigDecimal.valueOf(JsonSupport.num(tenant.get("monthly_budget_usd"), 0)),
                    (int) JsonSupport.num(limits.get("requests_per_minute"), 60),
                    (int) JsonSupport.num(limits.get("tokens_per_minute"), 0),
                    String.join(",", JsonSupport.asStringList(tenant.get("model_allowlist"))),
                    cacheEnabled,
                    threshold));
            created++;
        }
        log.info("Seeded {} new virtual keys from {} ({} total in store)", created, file, keys.count());
        if (skipped > 0) {
            log.warn("Skipped {} tenant(s) with no key in {}. The repository holds only a template; "
                    + "run 'python scripts/make_demo_secrets.py' and delete the database to seed real keys.",
                    skipped, file);
        }
    }
}

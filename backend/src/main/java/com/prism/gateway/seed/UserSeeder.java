package com.prism.gateway.seed;

import com.prism.gateway.config.JsonSupport;
import com.prism.gateway.config.PrismSettings;
import com.prism.gateway.domain.AppUserEntity;
import com.prism.gateway.domain.AppUserRepository;
import com.prism.gateway.security.PasswordHasher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.nio.file.Path;
import java.util.Map;

/**
 * Seeds sign-in accounts from data/seed_users.json. The JSON holds development
 * passwords; only their PBKDF2 hashes are stored. Existing users keep their row,
 * so a changed password is applied by deleting it from the database first.
 */
@Component
@Order(20)
public class UserSeeder implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(UserSeeder.class);

    private final AppUserRepository users;
    private final PrismSettings settings;
    private final ObjectMapper mapper;

    public UserSeeder(AppUserRepository users, PrismSettings settings, ObjectMapper mapper) {
        this.users = users;
        this.settings = settings;
        this.mapper = mapper;
    }

    @Override
    public void run(ApplicationArguments args) throws Exception {
        Path file = settings.seedFile("seed_users.json");
        Map<String, Object> root = JsonSupport.readObject(file, mapper);
        int created = 0;
        int skipped = 0;
        for (Object raw : JsonSupport.asList(root.get("users"))) {
            Map<String, Object> entry = JsonSupport.asMap(raw);
            String username = JsonSupport.str(entry.get("username"));
            String password = JsonSupport.str(entry.get("password"));
            if (username == null || password == null || password.isBlank()
                    || JsonSupport.str(entry.get("virtual_key")) == null
                    || JsonSupport.str(entry.get("virtual_key")).isBlank()) {
                skipped++;
                continue;
            }
            if (users.existsById(username)) {
                continue;
            }
            String role = JsonSupport.str(entry.get("role"));
            users.save(new AppUserEntity(
                    username,
                    JsonSupport.str(entry.get("display_name")) == null ? username
                            : JsonSupport.str(entry.get("display_name")),
                    PasswordHasher.hash(password),
                    role == null ? "USER" : role.toUpperCase(),
                    JsonSupport.str(entry.get("virtual_key"))));
            created++;
        }
        log.info("Seeded {} new users from {} ({} total)", created, file, users.count());
        if (skipped > 0) {
            log.warn("Skipped {} user(s) with no password or key in {}. The repository holds only a template; "
                    + "run 'python scripts/make_demo_secrets.py' and delete the database to seed real accounts.",
                    skipped, file);
        }
    }
}

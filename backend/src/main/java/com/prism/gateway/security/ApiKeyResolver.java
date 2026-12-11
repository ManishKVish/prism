package com.prism.gateway.security;

import com.prism.gateway.domain.AppUserEntity;
import com.prism.gateway.domain.AppUserRepository;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * Turns the data plane bearer value into a virtual key. The chat client sends a
 * user JWT; its virtual key is looked up on the server, so no key reaches the
 * browser. A plain virtual key still works, so existing clients and scripts do
 * not change.
 */
@Component
public class ApiKeyResolver {

    private final JwtService jwt;
    private final AppUserRepository users;

    public ApiKeyResolver(JwtService jwt, AppUserRepository users) {
        this.jwt = jwt;
        this.users = users;
    }

    public String resolve(String bearer) {
        if (bearer == null || bearer.isBlank()) {
            return null;
        }
        String value = bearer.trim();
        if (value.chars().filter(c -> c == '.').count() == 2) {
            Optional<JwtService.Claims> claims = jwt.verify(value);
            if (claims.isEmpty()) {
                return null;
            }
            return users.findById(claims.get().username())
                    .map(AppUserEntity::getVirtualKey)
                    .filter(key -> key != null && !key.isBlank())
                    .orElse(null);
        }
        return value;
    }
}

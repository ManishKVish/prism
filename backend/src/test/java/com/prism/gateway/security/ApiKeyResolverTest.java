package com.prism.gateway.security;

import com.prism.gateway.domain.AppUserEntity;
import com.prism.gateway.domain.AppUserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ApiKeyResolverTest {

    private JwtService jwt;
    private AppUserRepository users;
    private ApiKeyResolver resolver;

    @BeforeEach
    void setUp() {
        jwt = mock(JwtService.class);
        users = mock(AppUserRepository.class);
        resolver = new ApiKeyResolver(jwt, users);
    }

    @Test
    void aPlainVirtualKeyPassesThrough() {
        assertThat(resolver.resolve("prism-sk-search-1a2b3c")).isEqualTo("prism-sk-search-1a2b3c");
    }

    @Test
    void aUserJwtMapsToTheStoredKey() {
        when(jwt.verify("a.b.c")).thenReturn(Optional.of(
                new JwtService.Claims("analyst", "USER", "Analyst", 0)));
        when(users.findById("analyst")).thenReturn(Optional.of(user("prism-sk-research-4d5e6f")));

        assertThat(resolver.resolve("a.b.c")).isEqualTo("prism-sk-research-4d5e6f");
    }

    @Test
    void aBrokenJwtResolvesToNothing() {
        when(jwt.verify("a.b.c")).thenReturn(Optional.empty());

        assertThat(resolver.resolve("a.b.c")).isNull();
    }

    @Test
    void aUserWithoutAKeyResolvesToNothing() {
        when(jwt.verify("a.b.c")).thenReturn(Optional.of(
                new JwtService.Claims("ghost", "USER", "Ghost", 0)));
        when(users.findById("ghost")).thenReturn(Optional.of(user(null)));

        assertThat(resolver.resolve("a.b.c")).isNull();
    }

    @Test
    void anEmptyBearerResolvesToNothing() {
        assertThat(resolver.resolve(null)).isNull();
        assertThat(resolver.resolve("  ")).isNull();
    }

    private static AppUserEntity user(String virtualKey) {
        return new AppUserEntity("analyst", "Analyst", "pbkdf2$1$c2FsdA==$aGFzaA==", "USER", virtualKey);
    }
}

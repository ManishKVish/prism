package com.prism.gateway.security;

import com.prism.gateway.config.PrismSettings;
import com.prism.gateway.domain.AppUserEntity;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class JwtServiceTest {

    private static final String SECRET = "test-secret-that-is-long-enough-0123456789";
    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    private PrismSettings settings;
    private JwtService jwt;

    @BeforeEach
    void setUp() {
        settings = mock(PrismSettings.class);
        when(settings.jwtSecret()).thenReturn(SECRET);
        when(settings.jwtTtlMinutes()).thenReturn(60L);
        jwt = new JwtService(settings, MAPPER);
    }

    @Test
    void issuedTokenVerifiesWithItsClaims() {
        String token = jwt.issue(user("analyst", "USER"));

        Optional<JwtService.Claims> claims = jwt.verify(token);

        assertThat(claims).isPresent();
        assertThat(claims.get().username()).isEqualTo("analyst");
        assertThat(claims.get().role()).isEqualTo("USER");
        assertThat(claims.get().displayName()).isEqualTo("Analyst");
        assertThat(claims.get().isAdmin()).isFalse();
    }

    @Test
    void adminRoleIsRecognized() {
        String token = jwt.issue(user("admin", "admin"));

        assertThat(jwt.verify(token)).hasValueSatisfying(claims -> {
            assertThat(claims.isAdmin()).isTrue();
            assertThat(claims.role()).isEqualTo("ADMIN");
        });
    }

    @Test
    void aChangedPayloadBreaksTheSignature() {
        String token = jwt.issue(user("analyst", "USER"));
        String[] parts = token.split("\\.");
        String payload = new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8);
        String tampered = payload.replace("\"USER\"", "\"ADMIN\"");
        String forged = parts[0] + "." + Base64.getUrlEncoder().withoutPadding()
                .encodeToString(tampered.getBytes(StandardCharsets.UTF_8)) + "." + parts[2];

        assertThat(jwt.verify(forged)).isEmpty();
    }

    @Test
    void aTokenSignedWithAnotherSecretFails() {
        PrismSettings other = mock(PrismSettings.class);
        when(other.jwtSecret()).thenReturn("another-secret-that-is-long-enough-98765432");
        when(other.jwtTtlMinutes()).thenReturn(60L);
        String token = new JwtService(other, MAPPER).issue(user("admin", "ADMIN"));

        assertThat(jwt.verify(token)).isEmpty();
    }

    @Test
    void nonsenseIsRejectedWithoutAnException() {
        assertThat(jwt.verify(null)).isEmpty();
        assertThat(jwt.verify("")).isEmpty();
        assertThat(jwt.verify("not-a-jwt")).isEmpty();
        assertThat(jwt.verify("a.b.c")).isEmpty();
    }

    @Test
    void aShortConfiguredSecretStopsTheStartup() {
        PrismSettings shortSecret = mock(PrismSettings.class);
        when(shortSecret.jwtSecret()).thenReturn("too-short");
        when(shortSecret.jwtTtlMinutes()).thenReturn(60L);

        assertThatThrownBy(() -> new JwtService(shortSecret, MAPPER))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("at least 32 characters");
    }

    @Test
    void noConfiguredSecretStillSignsWithARandomKey() {
        PrismSettings blank = mock(PrismSettings.class);
        when(blank.jwtSecret()).thenReturn(" ");
        when(blank.jwtTtlMinutes()).thenReturn(60L);
        JwtService ephemeral = new JwtService(blank, MAPPER);

        String token = ephemeral.issue(user("viewer", "USER"));

        assertThat(ephemeral.verify(token)).isPresent();
        assertThat(new JwtService(blank, MAPPER).verify(token))
                .as("a second instance must not accept a token from the first")
                .isEmpty();
    }

    private static AppUserEntity user(String username, String role) {
        return new AppUserEntity(username, "Analyst", "pbkdf2$1$c2FsdA==$aGFzaA==", role, "prism-sk-test");
    }
}

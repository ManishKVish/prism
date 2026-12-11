package com.prism.gateway.security;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class PasswordHasherTest {

    @Test
    void theStoredValueDoesNotContainThePassword() {
        String stored = PasswordHasher.hash("Admin123!");

        assertThat(stored).startsWith("pbkdf2$").doesNotContain("Admin123!");
    }

    @Test
    void aCorrectPasswordMatches() {
        String stored = PasswordHasher.hash("Admin123!");

        assertThat(PasswordHasher.matches("Admin123!", stored)).isTrue();
    }

    @Test
    void aWrongPasswordDoesNotMatch() {
        String stored = PasswordHasher.hash("Admin123!");

        assertThat(PasswordHasher.matches("admin123!", stored)).isFalse();
        assertThat(PasswordHasher.matches("Admin123", stored)).isFalse();
        assertThat(PasswordHasher.matches("", stored)).isFalse();
    }

    @Test
    void aFreshSaltChangesTheStoredValue() {
        assertThat(PasswordHasher.hash("same-password"))
                .isNotEqualTo(PasswordHasher.hash("same-password"));
    }

    @Test
    void aMalformedStoredValueIsRejectedWithoutAnException() {
        assertThat(PasswordHasher.matches("x", null)).isFalse();
        assertThat(PasswordHasher.matches(null, "pbkdf2$1$c2FsdA==$aGFzaA==")).isFalse();
        assertThat(PasswordHasher.matches("x", "plain-text")).isFalse();
        assertThat(PasswordHasher.matches("x", "md5$1$salt$hash")).isFalse();
        assertThat(PasswordHasher.matches("x", "pbkdf2$not-a-number$c2FsdA==$aGFzaA==")).isFalse();
    }
}

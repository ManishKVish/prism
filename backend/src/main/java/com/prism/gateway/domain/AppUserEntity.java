package com.prism.gateway.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/**
 * A person who signs in to the console or the chat client. The role is either
 * {@code ADMIN} or {@code USER}. The virtual key is the tenant identity the
 * chat client spends through, so the browser never holds a key.
 */
@Entity
@Table(name = "app_user")
public class AppUserEntity {

    @Id
    @Column(length = 64)
    private String username;

    @Column(name = "display_name", nullable = false, length = 120)
    private String displayName;

    @Column(name = "password_hash", nullable = false, length = 256)
    private String passwordHash;

    @Column(nullable = false, length = 16)
    private String role;

    @Column(name = "virtual_key", length = 160)
    private String virtualKey;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    protected AppUserEntity() {
    }

    public AppUserEntity(String username, String displayName, String passwordHash, String role, String virtualKey) {
        this.username = username;
        this.displayName = displayName;
        this.passwordHash = passwordHash;
        this.role = role;
        this.virtualKey = virtualKey;
        this.createdAt = Instant.now();
    }

    public String getUsername() {
        return username;
    }

    public String getDisplayName() {
        return displayName;
    }

    public String getPasswordHash() {
        return passwordHash;
    }

    public String getRole() {
        return role;
    }

    public String getVirtualKey() {
        return virtualKey;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public boolean isAdmin() {
        return "ADMIN".equalsIgnoreCase(role);
    }
}

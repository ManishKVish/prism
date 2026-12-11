package com.prism.gateway.domain;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.List;

public interface CacheEntryRepository extends JpaRepository<CacheEntryEntity, String> {

    List<CacheEntryEntity> findByVirtualKeyAndModelAndExpiresAtAfter(String virtualKey, String model, Instant now);

    long countByVirtualKey(String virtualKey);

    List<CacheEntryEntity> findByVirtualKeyOrderByCreatedAtAsc(String virtualKey, Limit limit);

    int deleteByExpiresAtBefore(Instant now);
}

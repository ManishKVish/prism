package com.prism.gateway.domain;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;

public interface RequestLogRepository extends JpaRepository<RequestLogEntity, String> {

    List<RequestLogEntity> findAllByOrderByCreatedAtDesc(Limit limit);

    List<RequestLogEntity> findByVirtualKeyOrderByCreatedAtDesc(String virtualKey, Limit limit);

    @Query("""
            select count(l) from RequestLogEntity l
            where l.createdAt >= :since and l.cache = 'hit'
            """)
    long countHitsSince(@Param("since") Instant since);

    @Query("""
            select count(l) from RequestLogEntity l
            where l.createdAt >= :since
            """)
    long countSince(@Param("since") Instant since);
}

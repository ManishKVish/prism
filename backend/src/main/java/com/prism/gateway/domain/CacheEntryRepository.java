package com.prism.gateway.domain;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.time.Instant;
import java.util.List;

public interface CacheEntryRepository extends JpaRepository<CacheEntryEntity, String> {

    /**
     * Candidates for a semantic lookup, limited to rows whose vector came from
     * the same source. Comparing a 1536-number embedding with a 512-number word
     * vector would be meaningless. Rows from before the {@code embedding_model}
     * column existed are treated as word-matcher rows.
     */
    @Query("select c from CacheEntryEntity c where c.virtualKey = ?1 and c.model = ?2"
            + " and c.expiresAt > ?3"
            + " and (c.embeddingModel = ?4 or (c.embeddingModel is null and ?4 = 'lexical'))")
    List<CacheEntryEntity> findCandidates(String virtualKey, String model, Instant now, String embeddingModel);

    /** The same prompt, word for word. Costs nothing and needs no embedding call. */
    @Query("select c from CacheEntryEntity c where c.virtualKey = ?1 and c.model = ?2"
            + " and c.promptKey = ?3 and c.expiresAt > ?4 order by c.createdAt desc")
    List<CacheEntryEntity> findExact(String virtualKey, String model, String promptKey, Instant now);

    long countByVirtualKey(String virtualKey);

    List<CacheEntryEntity> findByVirtualKeyOrderByCreatedAtAsc(String virtualKey, Limit limit);

    int deleteByExpiresAtBefore(Instant now);
}

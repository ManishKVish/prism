package com.prism.gateway.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

/** Read side of the usage aggregate. Writes live in BudgetService (atomic JDBC statements). */
public interface UsageRecordRepository extends JpaRepository<UsageRecordEntity, String> {

    Optional<UsageRecordEntity> findByVirtualKeyAndPeriod(String virtualKey, String period);

    List<UsageRecordEntity> findByVirtualKeyAndPeriodBetweenOrderByPeriodAsc(
            String virtualKey, String from, String to);
}

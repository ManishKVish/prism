package com.prism.gateway.core;

import com.prism.gateway.domain.VirtualKeyEntity;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Budget admission and settlement.
 *
 * <p>Admission is one conditional UPDATE against the key's monthly row:
 * {@code spent + reserved + estimate <= budget}. A per-key in-process lock plus
 * autocommit statements make the insert-then-update pair safe under a burst,
 * so no request can over-admit. This is a single-instance guarantee, documented
 * in the README.
 *
 * <p>The completion cost is unknown at admission, so in-flight requests can
 * overshoot the budget by their own completion cost. We reserve the known
 * input cost only, which keeps the tiny-budget demo honest.
 */
@Service
public class BudgetService {

    public record Reservation(boolean admitted, BigDecimal reserved, String message) {
    }

    private final JdbcTemplate jdbc;
    private final ConcurrentHashMap<String, Object> locks = new ConcurrentHashMap<>();

    public BudgetService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public static String period() {
        return YearMonth.now(ZoneOffset.UTC).toString();
    }

    public Reservation reserve(VirtualKeyEntity key, BigDecimal estimate) {
        String id = id(key.getVirtualKey());
        BigDecimal budget = key.getMonthlyBudgetUsd();
        synchronized (lockFor(key.getVirtualKey())) {
            ensureRow(id, key.getVirtualKey());
            Integer updated = jdbc.update("""
                    update usage_record
                       set reserved_usd = reserved_usd + ?
                     where id = ?
                       and spent_usd + reserved_usd + ? <= ?
                    """, estimate, id, estimate, budget);
            if (updated == null || updated == 0) {
                return new Reservation(false, BigDecimal.ZERO,
                        "Monthly budget of $" + budget.stripTrailingZeros().toPlainString()
                                + " exhausted for this key");
            }
            return new Reservation(true, estimate, null);
        }
    }

    public void settle(String virtualKey, BigDecimal reserved, BigDecimal actual,
                       long promptTokens, long completionTokens, boolean cacheHit) {
        synchronized (lockFor(virtualKey)) {
            ensureRow(id(virtualKey), virtualKey);
            jdbc.update("""
                    update usage_record
                       set reserved_usd = case when reserved_usd - ? < 0 then 0 else reserved_usd - ? end,
                           spent_usd = spent_usd + ?,
                           requests = requests + 1,
                           prompt_tokens = prompt_tokens + ?,
                           completion_tokens = completion_tokens + ?,
                           cache_hits = cache_hits + ?
                     where id = ?
                    """, reserved, reserved, actual, promptTokens, completionTokens,
                    cacheHit ? 1 : 0, id(virtualKey));
        }
    }

    public void release(String virtualKey, BigDecimal reserved) {
        if (reserved.signum() <= 0) {
            return;
        }
        synchronized (lockFor(virtualKey)) {
            jdbc.update("""
                    update usage_record
                       set reserved_usd = case when reserved_usd - ? < 0 then 0 else reserved_usd - ? end
                     where id = ?
                    """, reserved, reserved, id(virtualKey));
        }
    }

    private void ensureRow(String id, String virtualKey) {
        try {
            jdbc.update("""
                    insert into usage_record
                        (id, virtual_key, period, spent_usd, reserved_usd, requests,
                         prompt_tokens, completion_tokens, cache_hits)
                    values (?, ?, ?, 0, 0, 0, 0, 0, 0)
                    """, id, virtualKey, period());
        } catch (DataIntegrityViolationException alreadyThere) {
            // Fine: the row exists. Only a second gateway instance can get here.
        }
    }

    private String id(String virtualKey) {
        return virtualKey + ":" + period();
    }

    private Object lockFor(String virtualKey) {
        return locks.computeIfAbsent(virtualKey, ignored -> new Object());
    }
}

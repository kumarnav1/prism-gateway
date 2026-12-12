package com.prism.gateway.metering;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Monthly usage aggregate (budget source of truth). Increments happen in RequestLogWriter. */
@Repository
public class UsageRepository {
  private final JdbcTemplate jdbc;

  public UsageRepository(JdbcTemplate jdbc) {
    this.jdbc = jdbc;
  }

  /** Budget window = calendar month in UTC; a new month starts a new row ("reset on read"). */
  public static LocalDate currentPeriod() {
    return LocalDate.now(ZoneOffset.UTC).withDayOfMonth(1);
  }

  /** Cheap primary-key read used on every request for the budget check. */
  public BigDecimal monthSpend(UUID keyId) {
    return jdbc.query("SELECT cost_usd FROM usage_monthly WHERE key_id = ? AND period = ?",
            (rs, i) -> rs.getBigDecimal(1), keyId, currentPeriod())
        .stream().findFirst().orElse(BigDecimal.ZERO);
  }

  public void resetMonth(UUID keyId) {
    jdbc.update("UPDATE usage_monthly SET requests=0, cache_hits=0, rejected=0, prompt_tokens=0,"
        + " completion_tokens=0, cost_usd=0 WHERE key_id=? AND period=?", keyId, currentPeriod());
  }
}

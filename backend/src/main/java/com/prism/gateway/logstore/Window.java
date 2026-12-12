package com.prism.gateway.logstore;

import com.prism.gateway.error.PrismException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;

/** A [from, to) time window parsed from ISO dates or datetimes. */
public record Window(Instant from, Instant to) {

  public static Window parse(String from, String to, Instant defaultFrom) {
    Instant f = from == null || from.isBlank() ? defaultFrom : parseInstant(from, false);
    Instant t = to == null || to.isBlank() ? Instant.now().plusSeconds(1) : parseInstant(to, true);
    if (!f.isBefore(t)) {
      throw PrismException.badRequest("'from' must be before 'to'");
    }
    return new Window(f, t);
  }

  public static Instant monthStart() {
    return LocalDate.now(ZoneOffset.UTC).withDayOfMonth(1).atStartOfDay(ZoneOffset.UTC).toInstant();
  }

  public static Instant hoursAgo(int h) {
    return Instant.now().minus(h, ChronoUnit.HOURS);
  }

  /** "2026-12-12" (date: 'to' means end of that day) or a full ISO-8601 datetime. */
  static Instant parseInstant(String s, boolean endOfDay) {
    String v = s.trim();
    try {
      if (v.length() == 10) {
        LocalDate d = LocalDate.parse(v);
        return (endOfDay ? d.plusDays(1) : d).atStartOfDay(ZoneOffset.UTC).toInstant();
      }
      try {
        return Instant.parse(v);
      } catch (DateTimeParseException e) {
        return OffsetDateTime.parse(v).toInstant();
      }
    } catch (DateTimeParseException e) {
      throw PrismException.badRequest("Invalid date/time '" + s + "'; use ISO-8601 (e.g. 2026-12-01 or 2026-12-12T10:00:00Z)");
    }
  }
}

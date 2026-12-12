package com.prism.gateway.keys;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.prism.gateway.common.Hashing;
import com.prism.gateway.config.PrismProperties;
import com.prism.gateway.error.PrismException;
import com.prism.gateway.metering.UsageRepository;
import com.prism.gateway.registry.GatewayRegistry;
import java.math.BigDecimal;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;

/** Virtual-key authentication (hash lookup + short TTL cache) and key lifecycle management. */
@Service
public class KeyService {
  private static final Pattern TEAM = Pattern.compile("^[a-z0-9][a-z0-9-]{1,40}$");
  private static final char[] ALPHABET = "abcdefghijkmnpqrstuvwxyz23456789".toCharArray();
  private static final SecureRandom RANDOM = new SecureRandom();

  private final KeyRepository repo;
  private final UsageRepository usage;
  private final GatewayRegistry registry;
  private final Cache<String, Optional<VirtualKey>> cache;

  public KeyService(KeyRepository repo, UsageRepository usage, GatewayRegistry registry, PrismProperties props) {
    this.repo = repo;
    this.usage = usage;
    this.registry = registry;
    this.cache = Caffeine.newBuilder()
        .expireAfterWrite(Duration.ofSeconds(Math.max(1, props.keyCacheSeconds())))
        .maximumSize(10_000)
        .build();
  }

  public record CreatedKey(KeyView key, String virtualKey) {}

  public record KeyRequest(
      String team,
      String description,
      BigDecimal monthlyBudgetUsd,
      Integer rpmLimit,
      List<String> modelAllowlist,
      Boolean cacheEnabled,
      BigDecimal cacheThreshold,
      Integer cacheTtlSeconds) {}

  // ---------------- authentication ----------------

  /** Extracts the bearer token; null if absent. */
  public static String bearer(String authorizationHeader) {
    if (authorizationHeader == null) {
      return null;
    }
    String h = authorizationHeader.trim();
    if (h.regionMatches(true, 0, "Bearer ", 0, 7)) {
      String t = h.substring(7).trim();
      return t.isEmpty() ? null : t;
    }
    return null;
  }

  /** Returns the active key or throws a 401 PrismException. */
  public VirtualKey authenticate(String rawKey) {
    if (rawKey == null) {
      throw PrismException.auth("Missing API key. Send 'Authorization: Bearer <virtual key>'.");
    }
    Optional<VirtualKey> key = cache.get(Hashing.sha256(rawKey), repo::findByHash);
    if (key == null || key.isEmpty()) {
      throw PrismException.auth("Invalid API key");
    }
    if (!key.get().active()) {
      throw PrismException.auth("This API key has been disabled");
    }
    return key.get();
  }

  // ---------------- admin lifecycle ----------------

  public List<KeyView> list() {
    return repo.findAll().stream().map(this::view).toList();
  }

  public List<VirtualKey> listKeys() {
    return repo.findAll();
  }

  public KeyView view(VirtualKey k) {
    return KeyView.of(k, usage.monthSpend(k.id()));
  }

  public VirtualKey get(UUID id) {
    return repo.findById(id).orElseThrow(() -> PrismException.adminNotFound("No key with id " + id));
  }

  /** Accepts a raw virtual key, a team name or a key id. */
  public Optional<VirtualKey> resolveRef(String ref) {
    if (ref == null || ref.isBlank()) {
      return Optional.empty();
    }
    String r = ref.trim();
    try {
      return repo.findById(UUID.fromString(r));
    } catch (IllegalArgumentException notUuid) {
      // fall through
    }
    Optional<VirtualKey> byTeam = repo.findByTeam(r);
    return byTeam.isPresent() ? byTeam : repo.findByHash(Hashing.sha256(r));
  }

  public CreatedKey create(KeyRequest req) {
    if (req.team() == null || !TEAM.matcher(req.team()).matches()) {
      throw PrismException.badRequest("team must match ^[a-z0-9][a-z0-9-]{1,40}$");
    }
    validateLimits(req.monthlyBudgetUsd(), req.rpmLimit(), req.modelAllowlist(), req.cacheThreshold(), req.cacheTtlSeconds(), true);
    String raw = generateKey(req.team());
    boolean cacheOn = Boolean.TRUE.equals(req.cacheEnabled());
    BigDecimal threshold = req.cacheThreshold() != null ? req.cacheThreshold() : (cacheOn ? new BigDecimal("0.92") : null);
    boolean inserted = repo.insertIfAbsent(req.team(), Hashing.sha256(raw), Hashing.keyHint(raw), req.description(),
        req.monthlyBudgetUsd(), req.rpmLimit(), null, dedupe(req.modelAllowlist()), cacheOn, threshold,
        req.cacheTtlSeconds() != null ? req.cacheTtlSeconds() : 86400);
    if (!inserted) {
      throw PrismException.conflict("Team '" + req.team() + "' already exists");
    }
    cache.invalidateAll();
    VirtualKey k = repo.findByTeam(req.team()).orElseThrow();
    return new CreatedKey(view(k), raw);
  }

  public KeyView update(UUID id, KeyRequest req) {
    VirtualKey k = get(id);
    BigDecimal budget = req.monthlyBudgetUsd() != null ? req.monthlyBudgetUsd() : k.monthlyBudgetUsd();
    int rpm = req.rpmLimit() != null ? req.rpmLimit() : k.rpmLimit();
    List<String> allow = req.modelAllowlist() != null ? dedupe(req.modelAllowlist()) : k.modelAllowlist();
    boolean cacheOn = req.cacheEnabled() != null ? req.cacheEnabled() : k.cacheEnabled();
    BigDecimal threshold = req.cacheThreshold() != null ? req.cacheThreshold() : k.cacheThreshold();
    if (cacheOn && threshold == null) {
      threshold = new BigDecimal("0.92");
    }
    int ttl = req.cacheTtlSeconds() != null ? req.cacheTtlSeconds() : k.cacheTtlSeconds();
    String description = req.description() != null ? req.description() : k.description();
    validateLimits(budget, rpm, allow, threshold, ttl, false);
    repo.update(id, description, budget, rpm, allow, cacheOn, threshold, ttl);
    cache.invalidateAll();
    return view(get(id));
  }

  public CreatedKey rotate(UUID id) {
    VirtualKey k = get(id);
    String raw = generateKey(k.team());
    repo.rotate(id, Hashing.sha256(raw), Hashing.keyHint(raw));
    cache.invalidateAll();
    return new CreatedKey(view(get(id)), raw);
  }

  public KeyView setStatus(UUID id, boolean active) {
    get(id);
    repo.setStatus(id, active ? "active" : "disabled");
    cache.invalidateAll();
    return view(get(id));
  }

  /** Resets the current month's budget counter (request logs are kept). */
  public KeyView resetUsage(UUID id) {
    get(id);
    usage.resetMonth(id);
    cache.invalidateAll();
    return view(get(id));
  }

  // ---------------- helpers ----------------

  private void validateLimits(BigDecimal budget, Integer rpm, List<String> allow, BigDecimal threshold, Integer ttl, boolean creating) {
    if (budget == null || budget.signum() < 0) {
      throw PrismException.badRequest("monthly_budget_usd is required and must be >= 0");
    }
    if (rpm == null || rpm < 1 || rpm > 100_000) {
      throw PrismException.badRequest("rpm_limit is required and must be between 1 and 100000");
    }
    if (allow == null || allow.isEmpty()) {
      throw PrismException.badRequest("model_allowlist must contain at least one alias or model");
    }
    for (String m : allow) {
      if (!registry.isKnownModelOrAlias(m)) {
        throw PrismException.badRequest("Unknown model or alias in model_allowlist: " + m);
      }
    }
    if (threshold != null && (threshold.signum() <= 0 || threshold.compareTo(BigDecimal.ONE) > 0)) {
      throw PrismException.badRequest("cache_threshold must be in (0, 1]");
    }
    if (ttl != null && (ttl < 60 || ttl > 30 * 86400)) {
      throw PrismException.badRequest("cache_ttl_seconds must be between 60 and 2592000");
    }
  }

  private static List<String> dedupe(List<String> in) {
    return new ArrayList<>(new LinkedHashSet<>(in));
  }

  static String generateKey(String team) {
    StringBuilder sb = new StringBuilder("prism-sk-").append(team).append('-');
    for (int i = 0; i < 24; i++) {
      sb.append(ALPHABET[RANDOM.nextInt(ALPHABET.length)]);
    }
    return sb.toString();
  }
}

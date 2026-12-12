package com.prism.gateway.pipeline;

import com.prism.gateway.cache.CacheHit;
import com.prism.gateway.cache.CacheabilityPolicy;
import com.prism.gateway.cache.Embedder;
import com.prism.gateway.cache.SemanticCache;
import com.prism.gateway.cache.SemanticCache.CacheQuery;
import com.prism.gateway.common.Hashing;
import com.prism.gateway.common.Json;
import com.prism.gateway.config.PrismProperties;
import com.prism.gateway.error.ErrorBodies;
import com.prism.gateway.error.PrismException;
import com.prism.gateway.keys.KeyService;
import com.prism.gateway.keys.VirtualKey;
import com.prism.gateway.limits.RateDecision;
import com.prism.gateway.limits.RateLimiter;
import com.prism.gateway.metering.CostCalculator;
import com.prism.gateway.metering.UsageRepository;
import com.prism.gateway.registry.AliasInfo;
import com.prism.gateway.registry.GatewayRegistry;
import com.prism.gateway.registry.GatewayRegistry.Target;
import com.prism.gateway.routerai.DifficultyClassifier;
import com.prism.gateway.routerai.RouteDecision;
import com.prism.gateway.routing.AllProvidersFailedException;
import com.prism.gateway.routing.ExecutionResult;
import com.prism.gateway.routing.FailoverExecutor;
import com.prism.gateway.provider.UpstreamStream;
import com.prism.gateway.logstore.RequestLogWriter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import okio.BufferedSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * The data-plane pipeline for POST /v1/chat/completions:
 *
 * <pre>
 * auth -> validate -> resolve model -> allowlist -> rate limit -> budget
 *      -> semantic cache (hit: respond, $0) -> [auto: difficulty router] -> failover executor
 *      -> forward / stream -> meter cost -> cache store -> request log + usage (always, exactly once)
 * </pre>
 *
 * Writes directly to the servlet response so streaming is a plain loop of write + flush on the
 * request's virtual thread (no buffering, no async machinery).
 */
@Service
public class GatewayService {
  private static final Logger log = LoggerFactory.getLogger(GatewayService.class);
  private static final Pattern REFUSAL = Pattern.compile(
      "^\\s*(\\[[^\\]]*\\]\\s*)?(i'?m sorry|i am sorry|sorry, i|i can'?t help|i cannot help|i can'?t assist|i cannot assist|i'?m unable|i am unable|as an ai)",
      Pattern.CASE_INSENSITIVE);

  private final KeyService keys;
  private final GatewayRegistry registry;
  private final RateLimiter limiter;
  private final UsageRepository usage;
  private final Embedder embedder;
  private final SemanticCache cache;
  private final DifficultyClassifier classifier;
  private final FailoverExecutor executor;
  private final CostCalculator costs;
  private final RequestLogWriter logWriter;
  private final PrismProperties props;

  public GatewayService(KeyService keys, GatewayRegistry registry, RateLimiter limiter, UsageRepository usage,
      Embedder embedder, SemanticCache cache, DifficultyClassifier classifier, FailoverExecutor executor,
      CostCalculator costs, RequestLogWriter logWriter, PrismProperties props) {
    this.keys = keys;
    this.registry = registry;
    this.limiter = limiter;
    this.usage = usage;
    this.embedder = embedder;
    this.cache = cache;
    this.classifier = classifier;
    this.executor = executor;
    this.costs = costs;
    this.logWriter = logWriter;
    this.props = props;
  }

  public void handle(HttpServletRequest req, HttpServletResponse resp) {
    RequestContext ctx = new RequestContext();
    try {
      process(req, resp, ctx);
    } catch (PrismException e) {
      ctx.status = e.logStatus() != null ? e.logStatus() : "error";
      ctx.httpStatus = e.httpStatus();
      ctx.errorType = e.type();
      writeError(resp, ctx, e);
    } catch (org.springframework.dao.DataAccessResourceFailureException e) {
      // e.g. DB connection pool exhausted / database unreachable: a clean, retryable 503 instead of a 500
      log.warn("Request {} rejected: database unavailable ({})", ctx.requestId, e.getMessage());
      ctx.status = "upstream_error";
      ctx.httpStatus = 503;
      ctx.errorType = "gateway_overloaded";
      writeError(resp, ctx, new PrismException(503, "gateway_overloaded", "upstream_error",
          "Gateway is temporarily overloaded; retry shortly").header("Retry-After", "2"));
    } catch (RuntimeException | IOException e) {
      log.error("Unexpected error in request {}", ctx.requestId, e);
      ctx.status = "internal_error";
      ctx.httpStatus = 500;
      ctx.errorType = "internal_error";
      writeError(resp, ctx, new PrismException(500, "internal_error", "internal_error", "Internal gateway error"));
    } finally {
      commitLog(ctx);
    }
  }

  /**
   * Writes the request log + usage increment once. Called BEFORE the response (or the final [DONE]) is sent,
   * so by the time a client has its answer the accounting is already committed and reconciles exactly.
   */
  private void commitLog(RequestContext ctx) {
    if (!ctx.logged) {
      ctx.logged = true;
      logWriter.write(ctx);
    }
  }

  private void process(HttpServletRequest req, HttpServletResponse resp, RequestContext ctx) throws IOException {
    // 1. authenticate
    String rawKey = KeyService.bearer(req.getHeader("Authorization"));
    ctx.keyHint = Hashing.keyHint(rawKey);
    VirtualKey key = keys.authenticate(rawKey);
    ctx.key = key;
    ctx.keyHint = key.keyHint();

    // 2. validate
    ChatRequest chat = ChatRequest.parse(req.getInputStream().readAllBytes());
    ctx.requestedModel = chat.model();
    ctx.stream = chat.stream();
    if (props.logPromptPreview() && chat.lastUserText() != null) {
      String t = chat.lastUserText().replaceAll("\\s+", " ").trim();
      ctx.promptPreview = t.length() > 120 ? t.substring(0, 120) + "…" : t;
    }

    // 3. resolve model / alias
    String model = chat.model();
    AliasInfo alias = registry.alias(model).orElse(null);
    if (alias == null && registry.model(model).isEmpty()) {
      throw PrismException.notFound("The model '" + model + "' does not exist. Allowed for this key: " + key.modelAllowlist());
    }
    // 4. allowlist
    if (!key.modelAllowlist().contains(model)) {
      throw PrismException.notAllowed("Model '" + model + "' is not allowed for this key. Allowed: " + key.modelAllowlist());
    }
    // 5. rate limit (atomic sliding window)
    RateDecision rd = limiter.tryAcquire(key.id(), key.rpmLimit());
    ctx.rateLimit = rd.limit();
    ctx.rateRemaining = rd.remaining();
    if (!rd.allowed()) {
      throw PrismException.rateLimited("Rate limit exceeded: " + key.rpmLimit() + " requests per minute for this key",
          rd.retryAfterSeconds());
    }
    // 6. budget (cheap PK read of the monthly aggregate)
    BigDecimal spent = usage.monthSpend(key.id());
    if (spent.compareTo(key.monthlyBudgetUsd()) >= 0) {
      throw PrismException.budget("Monthly budget of $" + key.monthlyBudgetUsd().stripTrailingZeros().toPlainString()
          + " exhausted for this key (spent $" + spent.stripTrailingZeros().toPlainString() + ")");
    }

    // 7. semantic cache
    Optional<String> bypass = CacheabilityPolicy.bypassReason(key, chat, req.getHeader("Cache-Control"));
    float[] vector = null;
    CacheQuery query = null;
    if (bypass.isEmpty()) {
      vector = embedder.embed(com.prism.gateway.cache.GuardTokens.stripForEmbedding(chat.lastUserText()));
      query = CacheQuery.of(key.id(), model, chat.contextHash(), chat.lastUserText(), vector, embedder.id());
      ctx.cacheLookup = true;
      Optional<CacheHit> hit = cache.lookup(query, key.cacheThreshold() == null ? 0.92 : key.cacheThreshold().doubleValue());
      if (hit.isPresent()) {
        serveCacheHit(resp, ctx, chat, hit.get());
        return;
      }
    } else {
      ctx.cacheBypassReason = bypass.get();
    }

    // 8. auto: classify difficulty -> tier alias
    String tierAlias = model;
    if (alias != null && alias.isRouter()) {
      String text = chat.lastUserText() == null ? "" : chat.lastUserText();
      RouteDecision d = classifier.classify(text, null);
      ctx.route = d;
      tierAlias = alias.routerConfig().get("smart".equals(d.tier()) ? "complex" : "simple");
    }
    List<Target> chain = registry.chainFor(tierAlias);
    long deadline = ctx.startNanos + registry.requestDeadlineMs() * 1_000_000L;

    // 9. execute
    if (chat.stream()) {
      stream(resp, ctx, chat, chain, deadline, query);
    } else {
      complete(resp, ctx, chat, key, model, tierAlias, chain, deadline, query);
    }
  }

  // ------------------------------------------------------------------ non-streaming

  private void complete(HttpServletResponse resp, RequestContext ctx, ChatRequest chat, VirtualKey key, String model,
      String tierAlias, List<Target> chain, long deadline, CacheQuery query) throws IOException {
    long u0 = System.nanoTime();
    ExecutionResult ex = run(ctx, chain, chat, false, deadline, u0);
    apply(ctx, ex);
    JsonNode body = ex.response().body();
    Usage u = usageOf(body, chat, contentOf(body));
    ctx.promptTokens = u.prompt;
    ctx.completionTokens = u.completion;
    ctx.usageEstimated = u.estimated;
    ctx.cost = costs.cost(ex.servedBy().model().name(), u.prompt, u.completion);

    // Response-quality escalation: a refusal/empty answer from a cheap tier is retried on the alias it
    // escalates to (config: escalate_to), if the key may use that tier or asked the gateway to route (auto).
    String content = contentOf(body);
    String escalateTo = registry.alias(tierAlias).map(AliasInfo::escalateTo).orElse(null);
    if (props.features().escalation() && escalateTo != null && isRefusal(body)
        && (key.modelAllowlist().contains(escalateTo) || registry.alias(model).map(AliasInfo::isRouter).orElse(false))) {
      try {
        ExecutionResult strong = executor.execute(registry.chainFor(escalateTo), chat.body(), false, deadline);
        JsonNode body2 = strong.response().body();
        Usage u2 = usageOf(body2, chat, contentOf(body2));
        ctx.escalated = true;
        ctx.attempts.addAll(strong.attempts());
        ctx.retries += strong.retries();
        ctx.fallback = strong.fallback();
        ctx.resolvedProvider = strong.servedBy().provider().name();
        ctx.resolvedModel = strong.servedBy().model().name();
        ctx.cost = ctx.cost.add(costs.cost(strong.servedBy().model().name(), u2.prompt, u2.completion));
        ctx.promptTokens += u2.prompt;
        ctx.completionTokens += u2.completion;
        ctx.usageEstimated |= u2.estimated;
        // usage reported to the client = everything billed (both attempts)
        ObjectNode merged = ((ObjectNode) body2).deepCopy();
        ObjectNode mu = merged.putObject("usage");
        mu.put("prompt_tokens", ctx.promptTokens);
        mu.put("completion_tokens", ctx.completionTokens);
        mu.put("total_tokens", ctx.promptTokens + ctx.completionTokens);
        body = merged;
        content = contentOf(body2);
      } catch (AllProvidersFailedException f) {
        ctx.attempts.addAll(f.attempts());
        log.info("Escalation failed for {}; returning original answer", ctx.requestId);
      }
    }
    ctx.upstreamNanos = System.nanoTime() - u0;
    ctx.status = "ok";
    ctx.httpStatus = 200;

    if (query != null && isCacheable(body, content)) {
      cache.store(query, body, ctx.resolvedProvider, ctx.resolvedModel, ctx.promptTokens, ctx.completionTokens,
          key.cacheTtlSeconds());
    }
    commitLog(ctx);
    writeJson(resp, ctx, 200, body.toString(), true, null);
  }

  // ------------------------------------------------------------------ streaming

  private void stream(HttpServletResponse resp, RequestContext ctx, ChatRequest chat, List<Target> chain,
      long deadline, CacheQuery query) throws IOException {
    long u0 = System.nanoTime();
    ExecutionResult ex = run(ctx, chain, chat, true, deadline, u0); // failover happens here, before any byte
    apply(ctx, ex);

    resp.setStatus(200);
    resp.setContentType("text/event-stream");
    resp.setCharacterEncoding("UTF-8");
    resp.setHeader("Cache-Control", "no-cache");
    resp.setHeader("X-Accel-Buffering", "no");
    PrismHeaders.apply(resp, ctx, false, null);
    ctx.httpStatus = 200;

    StringBuilder text = new StringBuilder();
    String finishReason = null;
    JsonNode usageNode = null;
    String completionId = null;
    String upstreamModel = null;
    boolean sawDone = false;
    boolean clientGone = false;
    String upstreamError = null;

    OutputStream out;
    try {
      out = resp.getOutputStream();
      resp.flushBuffer(); // commit headers now
    } catch (IOException e) {
      ex.stream().cancel();
      ex.stream().close();
      ctx.status = "client_disconnected";
      return;
    }

    try (UpstreamStream s = ex.stream()) {
      BufferedSource src = s.source();
      while (true) {
        String line;
        try {
          line = src.readUtf8Line();
        } catch (IOException e) {
          upstreamError = e instanceof java.io.InterruptedIOException ? "upstream idle timeout" : "upstream connection lost";
          break;
        }
        if (line == null) {
          break;
        }
        if (!line.startsWith("data:")) {
          continue;
        }
        String payload = line.substring(5).trim();
        if (payload.equals("[DONE]")) {
          sawDone = true;
          break;
        }
        try {
          JsonNode chunk = Json.read(payload);
          if (chunk.has("error")) {
            upstreamError = "provider sent an error event";
            break;
          }
          if (completionId == null) {
            completionId = Json.text(chunk, "id");
            upstreamModel = Json.text(chunk, "model");
          }
          JsonNode u = chunk.get("usage");
          if (u != null && u.isObject()) {
            usageNode = u;
          }
          JsonNode choice = chunk.path("choices").path(0);
          String delta = Json.text(choice.path("delta"), "content");
          if (delta != null) {
            text.append(delta);
          }
          String fr = Json.text(choice, "finish_reason");
          if (fr != null) {
            finishReason = fr;
          }
        } catch (RuntimeException malformed) {
          // forward as-is; malformed chunks are the provider's output, we don't rewrite them
        }
        try {
          out.write(("data: " + payload + "\n\n").getBytes(StandardCharsets.UTF_8));
          out.flush();
        } catch (IOException clientWriteFailed) {
          clientGone = true;
          s.cancel();
          break;
        }
      }
    }

    boolean failed = !clientGone && (!sawDone || upstreamError != null);
    if (clientGone) {
      ctx.status = "client_disconnected";
    } else if (failed) {
      ctx.status = "stream_error";
      ctx.errorType = "upstream_stream_error";
    } else {
      ctx.status = "ok";
    }
    ctx.upstreamNanos = System.nanoTime() - u0;

    // Meter from provider usage (final chunk). If the stream died before usage arrived, estimate
    // server-side from what was actually sent (never from client-declared counts) and flag it.
    if (usageNode != null) {
      ctx.promptTokens = usageNode.path("prompt_tokens").asInt(0);
      ctx.completionTokens = usageNode.path("completion_tokens").asInt(0);
    } else {
      ctx.promptTokens = chat.promptWords();
      ctx.completionTokens = ChatRequest.countWords(text.toString());
      ctx.usageEstimated = true;
    }
    ctx.cost = costs.cost(ex.servedBy().model().name(), ctx.promptTokens, ctx.completionTokens);

    if ("ok".equals(ctx.status) && query != null && (finishReason == null || "stop".equals(finishReason))
        && !text.isEmpty() && !looksLikeRefusal(text.toString())) {
      ObjectNode completion = Json.MAPPER.createObjectNode();
      completion.put("id", completionId != null ? completionId : "chatcmpl-" + ctx.requestId);
      completion.put("object", "chat.completion");
      completion.put("created", System.currentTimeMillis() / 1000);
      completion.put("model", upstreamModel != null ? upstreamModel : ctx.resolvedModel);
      ObjectNode choice = completion.putArray("choices").addObject();
      choice.put("index", 0);
      choice.putObject("message").put("role", "assistant").put("content", text.toString());
      choice.put("finish_reason", "stop");
      ObjectNode u = completion.putObject("usage");
      u.put("prompt_tokens", ctx.promptTokens);
      u.put("completion_tokens", ctx.completionTokens);
      u.put("total_tokens", ctx.promptTokens + ctx.completionTokens);
      cache.store(query, completion, ctx.resolvedProvider, ctx.resolvedModel, ctx.promptTokens, ctx.completionTokens,
          ctx.key.cacheTtlSeconds());
    }

    // Commit accounting BEFORE the client sees the end of the stream.
    commitLog(ctx);
    if (clientGone) {
      return;
    }
    try {
      if (failed) {
        // Documented mid-stream failure behaviour: error event + [DONE]; never splice another provider.
        String msg = "Upstream provider " + ctx.resolvedProvider + " failed mid-stream ("
            + (upstreamError != null ? upstreamError : "stream ended without [DONE]") + ")";
        out.write(("data: " + ErrorBodies.of("upstream_stream_error", msg) + "\n\n").getBytes(StandardCharsets.UTF_8));
      }
      out.write("data: [DONE]\n\n".getBytes(StandardCharsets.UTF_8));
      out.flush();
    } catch (IOException ignored) {
      // client went away after the last token; accounting is already recorded
    }
  }

  // ------------------------------------------------------------------ cache hit

  private void serveCacheHit(HttpServletResponse resp, RequestContext ctx, ChatRequest chat, CacheHit hit) throws IOException {
    ctx.cacheHit = true;
    ctx.status = "cache_hit";
    ctx.httpStatus = 200;
    ctx.cacheSimilarity = Math.round(hit.similarity() * 10000) / 10000.0;
    ctx.tokensSaved = hit.tokensSaved();
    ctx.cost = BigDecimal.ZERO;
    ctx.resolvedProvider = hit.originProvider();
    ctx.resolvedModel = hit.originModel();

    ObjectNode body = ((ObjectNode) hit.response()).deepCopy();
    ObjectNode zero = body.putObject("usage"); // no tokens were billed for this response
    zero.put("prompt_tokens", 0);
    zero.put("completion_tokens", 0);
    zero.put("total_tokens", 0);

    commitLog(ctx);
    if (!chat.stream()) {
      writeJson(resp, ctx, 200, body.toString(), true, hit.originLabel());
      return;
    }
    // Streaming request served from cache: replay as paced SSE chunks + [DONE].
    resp.setStatus(200);
    resp.setContentType("text/event-stream");
    resp.setCharacterEncoding("UTF-8");
    resp.setHeader("Cache-Control", "no-cache");
    resp.setHeader("X-Accel-Buffering", "no");
    PrismHeaders.apply(resp, ctx, false, hit.originLabel());
    String id = Optional.ofNullable(Json.text(body, "id")).orElse("chatcmpl-" + ctx.requestId);
    String modelName = Optional.ofNullable(Json.text(body, "model")).orElse(hit.originModel());
    long created = System.currentTimeMillis() / 1000;
    String content = contentOf(body);
    try {
      OutputStream out = resp.getOutputStream();
      writeChunk(out, chunk(id, created, modelName, Json.MAPPER.createObjectNode().put("role", "assistant").put("content", ""), null, null));
      String[] words = content.split(" ");
      for (int i = 0; i < words.length; i++) {
        String piece = i < words.length - 1 ? words[i] + " " : words[i];
        writeChunk(out, chunk(id, created, modelName, Json.MAPPER.createObjectNode().put("content", piece), null, null));
        sleep(10);
      }
      writeChunk(out, chunk(id, created, modelName, Json.MAPPER.createObjectNode(), "stop", zero));
      out.write("data: [DONE]\n\n".getBytes(StandardCharsets.UTF_8));
      out.flush();
    } catch (IOException e) {
      ctx.status = "client_disconnected";
    }
  }

  private static ObjectNode chunk(String id, long created, String model, ObjectNode delta, String finish, ObjectNode usage) {
    ObjectNode c = Json.MAPPER.createObjectNode();
    c.put("id", id);
    c.put("object", "chat.completion.chunk");
    c.put("created", created);
    c.put("model", model);
    ObjectNode choice = c.putArray("choices").addObject();
    choice.put("index", 0);
    choice.set("delta", delta);
    if (finish == null) {
      choice.putNull("finish_reason");
    } else {
      choice.put("finish_reason", finish);
    }
    if (usage != null) {
      c.set("usage", usage);
    }
    return c;
  }

  private static void writeChunk(OutputStream out, ObjectNode chunk) throws IOException {
    out.write(("data: " + chunk + "\n\n").getBytes(StandardCharsets.UTF_8));
    out.flush();
  }

  // ------------------------------------------------------------------ helpers

  private ExecutionResult run(RequestContext ctx, List<Target> chain, ChatRequest chat, boolean stream, long deadline, long u0) {
    try {
      return executor.execute(chain, chat.body(), stream, deadline);
    } catch (AllProvidersFailedException f) {
      ctx.upstreamNanos = System.nanoTime() - u0;
      ctx.attempts.addAll(f.attempts());
      ctx.retries = f.retries();
      if (f.clientError()) {
        throw new PrismException(400, "invalid_request_error", "upstream_error", f.getMessage());
      }
      if (!f.attempts().isEmpty() && f.attempts().stream().allMatch(a -> a.error() != null && a.error().startsWith("provider disabled"))) {
        throw new PrismException(503, "provider_not_configured", "upstream_error",
            "No provider for this model is configured on the gateway (" + f.attempts().get(0).error() + ")");
      }
      throw f.allTimeouts()
          ? PrismException.upstreamTimeout("All providers timed out (" + f.attempts().size() + " attempts)")
          : PrismException.upstream("All providers failed (" + f.attempts().size() + " attempts)");
    }
  }

  private static void apply(RequestContext ctx, ExecutionResult ex) {
    ctx.attempts.addAll(ex.attempts());
    ctx.retries = ex.retries();
    ctx.fallback = ex.fallback();
    ctx.resolvedProvider = ex.servedBy().provider().name();
    ctx.resolvedModel = ex.servedBy().model().name();
  }

  private record Usage(int prompt, int completion, boolean estimated) {}

  private static Usage usageOf(JsonNode body, ChatRequest chat, String content) {
    JsonNode u = body.get("usage");
    if (u != null && u.isObject() && u.has("prompt_tokens") && u.has("completion_tokens")) {
      return new Usage(u.get("prompt_tokens").asInt(0), u.get("completion_tokens").asInt(0), false);
    }
    return new Usage(chat.promptWords(), ChatRequest.countWords(content), true);
  }

  static String contentOf(JsonNode body) {
    String c = Json.text(body.path("choices").path(0).path("message"), "content");
    return c == null ? "" : c;
  }

  /**
   * A refusal/garbage answer that deserves escalation: no tool calls, not truncated, and the text is empty
   * or starts like a refusal. Tool-call answers legitimately have empty content and must not escalate.
   */
  static boolean isRefusal(JsonNode body) {
    JsonNode choice = body.path("choices").path(0);
    String finish = Json.text(choice, "finish_reason");
    JsonNode toolCalls = choice.path("message").get("tool_calls");
    if ("tool_calls".equals(finish) || "function_call".equals(finish) || "length".equals(finish)
        || (toolCalls != null && toolCalls.isArray() && !toolCalls.isEmpty())
        || choice.path("message").has("function_call")) {
      return false;
    }
    return looksLikeRefusal(contentOf(body));
  }

  static boolean looksLikeRefusal(String content) {
    return content == null || content.isBlank() || REFUSAL.matcher(content).find();
  }

  private static boolean isCacheable(JsonNode body, String content) {
    String finish = Json.text(body.path("choices").path(0), "finish_reason");
    return (finish == null || "stop".equals(finish)) && !looksLikeRefusal(content);
  }

  private static void writeJson(HttpServletResponse resp, RequestContext ctx, int status, String json,
      boolean includeCost, String cacheOrigin) throws IOException {
    byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
    resp.setStatus(status);
    resp.setContentType("application/json");
    resp.setCharacterEncoding("UTF-8");
    PrismHeaders.apply(resp, ctx, includeCost, cacheOrigin);
    resp.setContentLength(bytes.length);
    resp.getOutputStream().write(bytes);
    resp.flushBuffer();
  }

  private void writeError(HttpServletResponse resp, RequestContext ctx, PrismException e) {
    commitLog(ctx);
    if (resp.isCommitted()) {
      return;
    }
    try {
      resp.reset();
      e.headers().forEach(resp::setHeader);
      ctx.cacheHit = false;
      ctx.cost = BigDecimal.ZERO;
      String provider = ctx.resolvedProvider;
      ctx.resolvedProvider = null; // header shows "none" for rejections/failures
      writeJson(resp, ctx, e.httpStatus(), ErrorBodies.of(e.type(), e.getMessage()).toString(), true, null);
      ctx.resolvedProvider = provider;
    } catch (IOException io) {
      log.debug("Could not write error response: {}", io.toString());
    }
  }

  private static void sleep(long ms) {
    try {
      Thread.sleep(ms);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }
}

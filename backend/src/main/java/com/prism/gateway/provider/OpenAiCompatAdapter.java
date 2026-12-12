package com.prism.gateway.provider;

import com.prism.gateway.common.Json;
import com.prism.gateway.registry.GatewayRegistry.Target;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.ConnectException;
import java.net.UnknownHostException;
import java.time.Duration;
import okhttp3.Call;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** OpenAI wire format (/v1/chat/completions). Used for the mock providers and any OpenAI-compatible API. */
@Component
public class OpenAiCompatAdapter implements ProviderAdapter {
  private static final MediaType JSON = MediaType.get("application/json");
  private static final Duration MAX_CONNECT = Duration.ofSeconds(2);

  private final OkHttpClient client;

  public OpenAiCompatAdapter(OkHttpClient client) {
    this.client = client;
  }

  @Override
  public UpstreamResponse complete(Target target, ObjectNode body, Duration timeout) throws UpstreamException {
    ObjectNode b = body.deepCopy();
    b.put("model", target.model().upstreamModel());
    b.remove("stream");
    b.remove("stream_options");
    OkHttpClient c = client.newBuilder()
        .connectTimeout(min(timeout, MAX_CONNECT))
        .readTimeout(timeout)
        .writeTimeout(timeout)
        .callTimeout(timeout)
        .build();
    long t0 = System.nanoTime();
    try (Response r = c.newCall(request(target, b)).execute()) {
      String text = r.body() != null ? r.body().string() : "";
      long ms = elapsed(t0);
      if (r.code() != 200) {
        throw new UpstreamException(UpstreamException.Kind.HTTP, r.code(), summarize(r.code(), text), ms);
      }
      JsonNode json;
      try {
        json = Json.read(text);
      } catch (RuntimeException e) {
        throw new UpstreamException(UpstreamException.Kind.MALFORMED, 200, "malformed JSON from provider", ms);
      }
      JsonNode choices = json.get("choices");
      if (choices == null || !choices.isArray() || choices.isEmpty()) {
        throw new UpstreamException(UpstreamException.Kind.MALFORMED, 200, "provider response has no choices", ms);
      }
      return new UpstreamResponse(json, ms);
    } catch (UpstreamException e) {
      throw e;
    } catch (IOException e) {
      throw classify(e, elapsed(t0));
    }
  }

  @Override
  public UpstreamStream openStream(Target target, ObjectNode body, Duration timeout) throws UpstreamException {
    ObjectNode b = body.deepCopy();
    b.put("model", target.model().upstreamModel());
    b.put("stream", true);
    b.putObject("stream_options").put("include_usage", true); // real OpenAI-style providers need this for usage
    OkHttpClient c = client.newBuilder()
        .connectTimeout(min(timeout, MAX_CONNECT))
        .readTimeout(timeout) // time to headers AND max idle gap between chunks
        .writeTimeout(timeout)
        .callTimeout(Duration.ZERO)
        .build();
    long t0 = System.nanoTime();
    Call call = c.newCall(request(target, b));
    Response r = null;
    try {
      r = call.execute();
      long ms = elapsed(t0);
      if (r.code() != 200) {
        String text = r.body() != null ? r.body().string() : "";
        r.close();
        throw new UpstreamException(UpstreamException.Kind.HTTP, r.code(), summarize(r.code(), text), ms);
      }
      if (r.body() == null) {
        r.close();
        throw new UpstreamException(UpstreamException.Kind.MALFORMED, 200, "empty stream body", ms);
      }
      return new UpstreamStream(call, r, r.body().source(), ms);
    } catch (UpstreamException e) {
      throw e;
    } catch (IOException e) {
      if (r != null) {
        r.close();
      }
      throw classify(e, elapsed(t0));
    }
  }

  /** Caps max_tokens for providers that bill real money (protects the budget from huge completions). */
  static void applyTokenCap(Target target, ObjectNode body) {
    Integer cap = target.provider().maxTokensCap();
    if (cap == null) {
      return;
    }
    for (String field : new String[] {"max_tokens", "max_completion_tokens"}) {
      JsonNode v = body.get(field);
      if (v != null && v.isNumber() && v.asInt() > 0 && v.asInt() <= cap) {
        continue;
      }
      if (v != null || "max_tokens".equals(field)) {
        body.put(field, cap);
      }
    }
  }

  private static Request request(Target target, ObjectNode body) {
    applyTokenCap(target, body);
    String base = target.provider().baseUrl().replaceAll("/+$", "");
    Request.Builder rb = new Request.Builder()
        .url(base + "/chat/completions")
        .post(RequestBody.create(Json.write(body), JSON));
    if (target.provider().headers() != null) {
      target.provider().headers().forEach(rb::header);
    }
    String key = target.provider().apiKey();
    if (key != null && !key.isBlank()) {
      rb.header("Authorization", "Bearer " + key);
    }
    return rb.build();
  }

  static UpstreamException classify(IOException e, long ms) {
    if (e instanceof InterruptedIOException) {
      return new UpstreamException(UpstreamException.Kind.TIMEOUT, 0, "timeout after " + ms + " ms", ms);
    }
    if (e instanceof ConnectException || e instanceof UnknownHostException) {
      return new UpstreamException(UpstreamException.Kind.CONNECT, 0, "connection failed: " + e.getClass().getSimpleName(), ms);
    }
    return new UpstreamException(UpstreamException.Kind.IO, 0, "I/O error: " + e.getClass().getSimpleName(), ms);
  }

  /** Short, secret-free description of an upstream error for the request log. */
  static String summarize(int code, String body) {
    String msg = null;
    try {
      msg = Json.read(body).path("error").path("message").asString(null);
    } catch (RuntimeException ignored) {
      // not JSON
    }
    if (msg == null) {
      msg = body == null ? "" : body;
    }
    msg = msg.replaceAll("\\s+", " ").trim();
    if (msg.length() > 160) {
      msg = msg.substring(0, 160) + "…";
    }
    return "HTTP " + code + (msg.isEmpty() ? "" : ": " + msg);
  }

  private static Duration min(Duration a, Duration b) {
    return a.compareTo(b) <= 0 ? a : b;
  }

  private static long elapsed(long t0) {
    return (System.nanoTime() - t0) / 1_000_000;
  }
}

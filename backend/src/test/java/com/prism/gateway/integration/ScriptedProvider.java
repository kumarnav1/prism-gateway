package com.prism.gateway.integration;

import com.prism.gateway.common.Json;
import java.util.concurrent.atomic.AtomicInteger;
import okhttp3.mockwebserver.Dispatcher;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.RecordedRequest;
import okhttp3.mockwebserver.SocketPolicy;
import tools.jackson.databind.JsonNode;

/** OpenAI-compatible fake upstream with switchable failure modes. */
class ScriptedProvider extends Dispatcher {
  enum Mode { OK, DOWN, MIDSTREAM_CUT }

  final String name;
  volatile Mode mode = Mode.OK;
  final AtomicInteger calls = new AtomicInteger();

  ScriptedProvider(String name) {
    this.name = name;
  }

  @Override
  public MockResponse dispatch(RecordedRequest request) {
    calls.incrementAndGet();
    if (mode == Mode.DOWN) {
      return new MockResponse().setResponseCode(503).setBody("{\"error\":{\"message\":\"down\",\"type\":\"server_error\"}}");
    }
    JsonNode body = Json.read(request.getBody().readUtf8());
    String model = body.path("model").asString("");
    String prompt = body.path("messages").path(body.path("messages").size() - 1).path("content").asString("");
    String reply0 = "[" + name + ":" + model + "] answer about " + prompt;
    String reply = reply0;
    int pt = prompt.split("\\s+").length;
    int ct = reply.split("\\s+").length;
    if (body.path("stream").asBoolean(false)) {
      StringBuilder sse = new StringBuilder();
      for (String w : reply.split(" ")) {
        sse.append("data: {\"id\":\"c1\",\"object\":\"chat.completion.chunk\",\"model\":\"").append(model)
            .append("\",\"choices\":[{\"index\":0,\"delta\":{\"content\":\"").append(w).append(" \"},\"finish_reason\":null}]}\n\n");
      }
      sse.append("data: {\"id\":\"c1\",\"object\":\"chat.completion.chunk\",\"model\":\"").append(model)
          .append("\",\"choices\":[{\"index\":0,\"delta\":{},\"finish_reason\":\"stop\"}],\"usage\":{\"prompt_tokens\":")
          .append(pt).append(",\"completion_tokens\":").append(ct).append(",\"total_tokens\":").append(pt + ct).append("}}\n\n");
      sse.append("data: [DONE]\n\n");
      MockResponse r = new MockResponse().setHeader("Content-Type", "text/event-stream").setBody(sse.toString());
      if (mode == Mode.MIDSTREAM_CUT) {
        r.setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY);
      }
      return r;
    }
    if (body.has("tools")) {
      return new MockResponse().setHeader("Content-Type", "application/json").setBody(
          "{\"id\":\"c1\",\"object\":\"chat.completion\",\"model\":\"" + model + "\",\"choices\":[{\"index\":0,"
              + "\"message\":{\"role\":\"assistant\",\"content\":null,\"tool_calls\":[{\"id\":\"t1\",\"type\":\"function\","
              + "\"function\":{\"name\":\"get_weather\",\"arguments\":\"{}\"}}]},\"finish_reason\":\"tool_calls\"}],"
              + "\"usage\":{\"prompt_tokens\":5,\"completion_tokens\":3,\"total_tokens\":8}}");
    }
    if (prompt.contains("[refuse]") && model.endsWith("-small")) {
      reply = "I'm sorry, but I can't help with that.";
      ct = reply.split("\\s+").length;
    }
    String json = "{\"id\":\"c1\",\"object\":\"chat.completion\",\"model\":\"" + model + "\",\"choices\":[{\"index\":0,"
        + "\"message\":{\"role\":\"assistant\",\"content\":" + Json.write(reply) + "},\"finish_reason\":\"stop\"}],"
        + "\"usage\":{\"prompt_tokens\":" + pt + ",\"completion_tokens\":" + ct + ",\"total_tokens\":" + (pt + ct) + "}}";
    return new MockResponse().setHeader("Content-Type", "application/json").setBody(json);
  }
}

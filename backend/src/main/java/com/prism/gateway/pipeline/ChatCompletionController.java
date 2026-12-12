package com.prism.gateway.pipeline;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/** OpenAI-compatible data plane. All logic lives in {@link GatewayService}. */
@RestController
public class ChatCompletionController {
  private final GatewayService gateway;

  public ChatCompletionController(GatewayService gateway) {
    this.gateway = gateway;
  }

  @PostMapping("/v1/chat/completions")
  public void chatCompletions(HttpServletRequest request, HttpServletResponse response) {
    gateway.handle(request, response);
  }
}

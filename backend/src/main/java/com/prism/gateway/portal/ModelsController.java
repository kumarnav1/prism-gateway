package com.prism.gateway.portal;

import com.prism.gateway.keys.KeyService;
import com.prism.gateway.keys.VirtualKey;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/** OpenAI-compatible model listing: the aliases this key may call. */
@RestController
public class ModelsController {
  private final KeyService keys;

  public ModelsController(KeyService keys) {
    this.keys = keys;
  }

  @GetMapping("/v1/models")
  public Map<String, Object> models(@RequestHeader(value = "Authorization", required = false) String auth) {
    VirtualKey k = keys.authenticate(KeyService.bearer(auth));
    List<Map<String, Object>> data = k.modelAllowlist().stream()
        .map(m -> Map.<String, Object>of("id", m, "object", "model", "owned_by", "prism"))
        .toList();
    return Map.of("object", "list", "data", data);
  }
}

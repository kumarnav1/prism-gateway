package com.prism.gateway.unit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.prism.gateway.error.PrismException;
import com.prism.gateway.pipeline.ChatRequest;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class RequestValidationTest {
  static ChatRequest parse(String s) {
    return ChatRequest.parse(s.getBytes(StandardCharsets.UTF_8));
  }

  @Test
  void rejectsMalformedBodies() {
    for (String bad : new String[] {"", "not json", "[]", "{\"messages\":[{\"role\":\"user\",\"content\":\"x\"}]}",
        "{\"model\":\"fast\",\"messages\":[]}", "{\"model\":\"fast\",\"messages\":[{\"content\":\"x\"}]}",
        "{\"model\":\"fast\",\"stream\":\"yes\",\"messages\":[{\"role\":\"user\",\"content\":\"x\"}]}"}) {
      assertThatThrownBy(() -> parse(bad)).isInstanceOf(PrismException.class)
          .satisfies(e -> assertThat(((PrismException) e).httpStatus()).isEqualTo(400));
    }
  }

  @Test
  void parsesMultimodalTextParts() {
    ChatRequest r = parse("{\"model\":\"fast\",\"messages\":[{\"role\":\"user\",\"content\":[{\"type\":\"text\",\"text\":\"hello\"},{\"type\":\"text\",\"text\":\"world\"}]}]}");
    assertThat(r.lastUserText()).isEqualTo("hello world");
  }

  @Test
  void streamFlag() {
    assertThat(parse("{\"model\":\"fast\",\"stream\":true,\"messages\":[{\"role\":\"user\",\"content\":\"x\"}]}").stream()).isTrue();
  }
}

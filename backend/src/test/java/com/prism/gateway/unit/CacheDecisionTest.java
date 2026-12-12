package com.prism.gateway.unit;

import static org.assertj.core.api.Assertions.assertThat;

import com.prism.gateway.cache.CacheabilityPolicy;
import com.prism.gateway.cache.GuardTokens;
import com.prism.gateway.cache.PromptNormalizer;
import com.prism.gateway.keys.VirtualKey;
import com.prism.gateway.pipeline.ChatRequest;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CacheDecisionTest {

  static VirtualKey key(boolean cacheOn) {
    return new VirtualKey(UUID.randomUUID(), "t", "hint", "active", null, BigDecimal.TEN, 60, null,
        List.of("fast"), cacheOn, new BigDecimal("0.92"), 86400, Instant.now(), null);
  }

  static ChatRequest req(String json) {
    return ChatRequest.parse(json.getBytes(StandardCharsets.UTF_8));
  }

  static ChatRequest user(String text) {
    return req("{\"model\":\"fast\",\"messages\":[{\"role\":\"user\",\"content\":\"" + text + "\"}]}");
  }

  @Test
  void guardTokensSeparateNumbersAndIds() {
    assertThat(GuardTokens.extract("What is 2+2?")).isNotEqualTo(GuardTokens.extract("What is 2+3?"));
    assertThat(GuardTokens.extract("status of order 1234")).isNotEqualTo(GuardTokens.extract("status of order 5678"));
    // differently-salted prompts (as the smoke test sends) must not match each other
    assertThat(GuardTokens.extract("(3fa9c2d1) What is a load balancer?"))
        .isNotEqualTo(GuardTokens.extract("(a7b2e910) What is a load balancer?"));
    // same salt + paraphrase: guards equal, so similarity decides
    assertThat(GuardTokens.extract("(3fa9c2d1) How do I reset my password on the dashboard?"))
        .isEqualTo(GuardTokens.extract("(3fa9c2d1) What are the steps to reset my dashboard password?"));
  }

  @Test
  void plainWordsAreNotGuardTokens() {
    assertThat(GuardTokens.extract("How do I reset my two-factor authentication on the dashboard?")).isEmpty();
    assertThat(GuardTokens.extract("don't worry")).isEmpty();
  }

  @Test
  void quotedLiteralsAndEmailsAreGuarded() {
    assertThat(GuardTokens.extract("Translate 'good morning' to Spanish")).contains("q:good morning");
    assertThat(GuardTokens.extract("mail jordan.lee@example.com")).contains("e:jordan.lee@example.com");
  }

  @Test
  void stripForEmbeddingRemovesIdsOnly() {
    assertThat(GuardTokens.stripForEmbedding("(3fa9c2d1) How do I reset my password?"))
        .isEqualTo("How do I reset my password?");
  }

  @Test
  void normalizer() {
    assertThat(PromptNormalizer.normalize("  How do I RESET my Password?? ")).isEqualTo("how do i reset my password");
  }

  @Test
  void cacheDisabledKeyBypasses() {
    assertThat(CacheabilityPolicy.bypassReason(key(false), user("hello"), null)).contains("cache_disabled");
  }

  @Test
  void timeSensitivePromptsAreNotCached() {
    assertThat(CacheabilityPolicy.bypassReason(key(true), user("What is the current status of the payments service?"), null))
        .contains("time_sensitive");
    assertThat(CacheabilityPolicy.bypassReason(key(true), user("What is a load balancer?"), null)).isEmpty();
  }

  @Test
  void clientCanOptOut() {
    assertThat(CacheabilityPolicy.bypassReason(key(true), user("What is a load balancer?"), "no-cache"))
        .contains("client_no_cache");
  }

  @Test
  void nonDeterministicRequestsBypass() {
    assertThat(CacheabilityPolicy.bypassReason(key(true),
        req("{\"model\":\"fast\",\"n\":2,\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}]}"), null)).contains("n_gt_1");
    assertThat(CacheabilityPolicy.bypassReason(key(true),
        req("{\"model\":\"fast\",\"temperature\":1.5,\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}]}"), null))
        .contains("high_temperature");
  }

  @Test
  void multiTurnContextIsPartOfTheCacheKey() {
    ChatRequest a = req("{\"model\":\"fast\",\"messages\":[{\"role\":\"user\",\"content\":\"What is connection pooling?\"},"
        + "{\"role\":\"assistant\",\"content\":\"Reusing connections.\"},{\"role\":\"user\",\"content\":\"What happens when the pool is exhausted?\"}]}");
    ChatRequest b = user("What happens when the pool is exhausted?");
    assertThat(a.lastUserText()).isEqualTo(b.lastUserText());
    assertThat(a.contextHash()).isNotEqualTo(b.contextHash());
  }
}

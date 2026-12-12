package com.prism.gateway.routerai;

import com.prism.gateway.cache.Embedder;
import com.prism.gateway.config.PrismProperties;
import okhttp3.OkHttpClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class RouterConfig {
  private static final Logger log = LoggerFactory.getLogger(RouterConfig.class);

  @Bean
  public DifficultyClassifier difficultyClassifier(Embedder embedder, PrismProperties props, OkHttpClient http) {
    PrismProperties.Router r = props.router();
    LlmJudge judge = null;
    if (r.judgeEnabled() && r.judgeApiKey() != null && !r.judgeApiKey().isBlank()) {
      judge = new LlmJudge(http, r.judgeBaseUrl(), r.judgeApiKey(), r.judgeModel(), r.judgeTimeoutMs(), r.judgeDailyCap());
      log.info("Router layer 2 (LLM judge) enabled: model={}, timeout={}ms, dailyCap={}", r.judgeModel(), r.judgeTimeoutMs(), r.judgeDailyCap());
    } else {
      log.info("Router layer 2 (LLM judge) disabled; layer-1 local classifier only");
    }
    return new DifficultyClassifier(embedder, judge); // exemplars load in the background
  }
}

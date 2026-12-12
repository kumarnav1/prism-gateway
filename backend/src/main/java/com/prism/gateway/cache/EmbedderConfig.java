package com.prism.gateway.cache;

import com.prism.gateway.config.PrismProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class EmbedderConfig {
  private static final Logger log = LoggerFactory.getLogger(EmbedderConfig.class);

  @Bean
  public Embedder embedder(PrismProperties props) {
    return new AsyncEmbedder(props.embedder());
  }

  /** onnx-minilm (default) or bow. Falls back to bag-of-words if the ONNX model cannot load. */
  public static Embedder create(String name) {
    if ("bow".equalsIgnoreCase(name)) {
      log.info("Embedder: bag-of-words fallback");
      return new BagOfWordsEmbedder();
    }
    try {
      long t0 = System.nanoTime();
      Embedder e = new OnnxMiniLmEmbedder();
      e.embed("warm up");
      log.info("Embedder: {} loaded in {} ms", e.id(), (System.nanoTime() - t0) / 1_000_000);
      return e;
    } catch (Throwable t) {
      log.warn("ONNX embedder failed to load ({}); falling back to bag-of-words", t.toString());
      return new BagOfWordsEmbedder();
    }
  }
}

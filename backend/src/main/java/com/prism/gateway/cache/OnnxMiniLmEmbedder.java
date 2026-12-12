package com.prism.gateway.cache;

import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.onnx.AbstractInProcessEmbeddingModel;
import dev.langchain4j.model.embedding.onnx.OnnxBertBiEncoder;
import dev.langchain4j.model.embedding.onnx.PoolingMode;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;

/**
 * all-MiniLM-L6-v2 (quantized, 384-dim) running in-process via ONNX Runtime. The model ships inside the jar:
 * no network call, no per-request cost, works offline.
 *
 * <p>The ONNX session is built here (instead of LangChain4j's default) so its thread pool follows the CPUs the
 * JVM can actually use: by default ONNX sizes it from the host's cores, which oversubscribes a container capped
 * at 0.1 CPU and stalls every request. Override with PRISM_EMBEDDER_THREADS.
 */
public class OnnxMiniLmEmbedder implements Embedder {
  private static final String MODEL = "/all-minilm-l6-v2-q.onnx";
  private static final String TOKENIZER = "/all-minilm-l6-v2-q-tokenizer.json";

  private final Model model;

  public OnnxMiniLmEmbedder() {
    this.model = new Model(threads());
  }

  static int threads() {
    String env = System.getenv("PRISM_EMBEDDER_THREADS");
    if (env != null && !env.isBlank()) {
      return Math.max(1, Integer.parseInt(env.trim()));
    }
    return Math.max(1, Math.min(Runtime.getRuntime().availableProcessors(), 4));
  }

  @Override
  public float[] embed(String text) {
    String t = text == null || text.isBlank() ? " " : text;
    return Embedder.normalize(model.embedAll(List.of(TextSegment.from(t))).content().get(0).vector());
  }

  @Override
  public String id() {
    return "onnx-all-minilm-l6-v2-q";
  }

  /** LangChain4j in-process model backed by our own OrtSession. Single segments run on the calling thread. */
  private static final class Model extends AbstractInProcessEmbeddingModel {
    private final OnnxBertBiEncoder encoder;

    Model(int threads) {
      super(Runnable::run);
      try (InputStream modelIn = OnnxMiniLmEmbedder.class.getResourceAsStream(MODEL);
          InputStream tokIn = OnnxMiniLmEmbedder.class.getResourceAsStream(TOKENIZER)) {
        if (modelIn == null || tokIn == null) {
          throw new IllegalStateException("MiniLM model resources not found on classpath");
        }
        OrtEnvironment env = OrtEnvironment.getEnvironment();
        OrtSession.SessionOptions opts = new OrtSession.SessionOptions();
        opts.setIntraOpNumThreads(threads);
        opts.setInterOpNumThreads(1);
        OrtSession session = env.createSession(modelIn.readAllBytes(), opts);
        this.encoder = new OnnxBertBiEncoder(env, session, tokIn, PoolingMode.MEAN);
      } catch (IOException | OrtException e) {
        throw new IllegalStateException("Cannot load MiniLM ONNX model", e);
      }
    }

    @Override
    protected OnnxBertBiEncoder model() {
      return encoder;
    }
  }
}

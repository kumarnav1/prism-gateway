package com.prism.gateway.cache;

import java.util.concurrent.CompletableFuture;

/**
 * Loads the real embedder on a background thread so the web server can bind its port (and answer /health)
 * while the ONNX model initialises; calls to embed()/id() wait until it is ready. Matters on tiny hosts
 * (Render free = 0.1 CPU) where model loading takes tens of seconds.
 */
public class AsyncEmbedder implements Embedder {
  private final CompletableFuture<Embedder> delegate = new CompletableFuture<>();

  public AsyncEmbedder(String name) {
    Thread.ofPlatform().name("embedder-loader").daemon(true).start(() -> {
      try {
        delegate.complete(EmbedderConfig.create(name));
      } catch (Throwable t) {
        delegate.completeExceptionally(t);
      }
    });
  }

  public boolean isReady() {
    return delegate.isDone() && !delegate.isCompletedExceptionally();
  }

  @Override
  public float[] embed(String text) {
    return delegate.join().embed(text);
  }

  @Override
  public String id() {
    return delegate.join().id();
  }
}

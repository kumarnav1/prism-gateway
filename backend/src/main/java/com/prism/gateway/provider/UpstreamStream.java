package com.prism.gateway.provider;

import java.io.Closeable;
import okhttp3.Call;
import okhttp3.Response;
import okio.BufferedSource;

/** An open upstream SSE stream (status 200 already received). Caller must close it. */
public record UpstreamStream(Call call, Response response, BufferedSource source, long latencyToHeadersMs) implements Closeable {
  public void cancel() {
    call.cancel();
  }

  @Override
  public void close() {
    response.close();
  }
}

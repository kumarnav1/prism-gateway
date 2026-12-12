package com.prism.gateway.routing;

import java.util.List;

public class AllProvidersFailedException extends Exception {
  private final List<Attempt> attempts;
  private final int retries;
  private final boolean allTimeouts;
  private final boolean clientError;

  public AllProvidersFailedException(String message, List<Attempt> attempts, int retries, boolean allTimeouts, boolean clientError) {
    super(message);
    this.attempts = List.copyOf(attempts);
    this.retries = retries;
    this.allTimeouts = allTimeouts;
    this.clientError = clientError;
  }

  public List<Attempt> attempts() { return attempts; }
  public int retries() { return retries; }
  public boolean allTimeouts() { return allTimeouts; }
  /** The provider rejected the request itself as invalid (HTTP 400/422): retrying elsewhere won't help. */
  public boolean clientError() { return clientError; }
}

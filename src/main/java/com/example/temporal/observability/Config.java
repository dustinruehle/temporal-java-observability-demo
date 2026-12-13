package com.example.temporal.observability;

/** Settings read from environment variables, with defaults for a local dev server. */
public final class Config {
  public static final String ADDRESS = env("TEMPORAL_ADDRESS", "localhost:7283");
  public static final String NAMESPACE = env("TEMPORAL_NAMESPACE", "default");
  public static final String TASK_QUEUE = env("TASK_QUEUE", "observability-demo");
  public static final int METRICS_PORT = Integer.parseInt(env("METRICS_PORT", "9471"));

  private Config() {}

  private static String env(String name, String fallback) {
    String value = System.getenv(name);
    return value == null || value.isBlank() ? fallback : value;
  }
}

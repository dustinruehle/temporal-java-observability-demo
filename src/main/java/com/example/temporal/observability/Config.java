package com.example.temporal.observability;

import io.temporal.serviceclient.WorkflowServiceStubsOptions;

/**
 * Settings read from environment variables. Gradle also loads them from a .env file in the repo
 * root; a variable set in your shell wins over the file.
 *
 * <p>DEMO_TARGET picks where the demo connects: {@code local} (default) for a dev server, or
 * {@code cloud} for Temporal Cloud with an API key.
 */
public final class Config {
  public static final boolean CLOUD = "cloud".equalsIgnoreCase(env("DEMO_TARGET", "local"));
  public static final String ADDRESS =
      CLOUD ? required("TEMPORAL_ADDRESS") : env("LOCAL_TEMPORAL_ADDRESS", "localhost:7283");
  public static final String NAMESPACE =
      CLOUD ? required("TEMPORAL_NAMESPACE") : env("LOCAL_TEMPORAL_NAMESPACE", "default");
  public static final String TASK_QUEUE = env("TASK_QUEUE", "java-observability-demo");
  public static final int METRICS_PORT = Integer.parseInt(env("METRICS_PORT", "9471"));
  /** Local dev server Web UI, for the run links in failure log lines. */
  public static final String LOCAL_UI = env("LOCAL_TEMPORAL_UI", "http://localhost:8283");

  private Config() {}

  /** Connection options for the selected target. Cloud uses TLS and an API key. */
  public static WorkflowServiceStubsOptions.Builder serviceOptions() {
    WorkflowServiceStubsOptions.Builder options =
        WorkflowServiceStubsOptions.newBuilder().setTarget(ADDRESS);
    if (CLOUD) {
      String apiKey = required("TEMPORAL_API_KEY");
      options.setEnableHttps(true).addApiKey(() -> apiKey);
    }
    return options;
  }

  /** One line that says where the process connected, without the API key. */
  public static String describe() {
    return (CLOUD ? "Temporal Cloud" : "local dev server")
        + " at "
        + ADDRESS
        + " (Namespace "
        + NAMESPACE
        + ", Task Queue "
        + TASK_QUEUE
        + ")";
  }

  private static String env(String name, String fallback) {
    String value = System.getenv(name);
    return value == null || value.isBlank() ? fallback : value;
  }

  private static String required(String name) {
    String value = System.getenv(name);
    if (value == null || value.isBlank()) {
      throw new IllegalStateException(
          "DEMO_TARGET=cloud needs " + name + ". Set it in .env (see .env.example).");
    }
    return value;
  }
}

package com.example.temporal.observability;

import io.temporal.activity.ActivityOptions;
import io.temporal.workflow.Workflow;
import java.time.Duration;

public class ShipOrderWorkflowImpl implements ShipOrderWorkflow {
  private final DemoActivities activities =
      Workflow.newActivityStub(
          DemoActivities.class,
          ActivityOptions.newBuilder().setStartToCloseTimeout(Duration.ofSeconds(10)).build());

  @Override
  public String run(OrderRequest request) {
    if (request.simulateBug) {
      // Not a TemporalFailure, so it fails the Workflow Task, not the run. Temporal retries the
      // task, and the run stays Running until you fix the code and deploy, or terminate it.
      throw new IllegalStateException("bug: no shipping address for order " + request.orderId);
    }
    return activities.createLabel(request);
  }
}

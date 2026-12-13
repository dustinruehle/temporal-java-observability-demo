package com.example.temporal.observability;

import io.temporal.activity.ActivityOptions;
import io.temporal.common.RetryOptions;
import io.temporal.workflow.Workflow;
import java.time.Duration;

public class ProcessPaymentWorkflowImpl implements ProcessPaymentWorkflow {
  private final DemoActivities activities =
      Workflow.newActivityStub(
          DemoActivities.class,
          ActivityOptions.newBuilder()
              .setStartToCloseTimeout(Duration.ofSeconds(10))
              .setRetryOptions(RetryOptions.newBuilder().setMaximumAttempts(3).build())
              .build());

  @Override
  public String run(OrderRequest request) {
    // A non-retryable Activity failure fails this Workflow Execution, which
    // increments the temporal_workflow_failed SDK metric for this Workflow Type.
    return activities.chargeCard(request);
  }
}

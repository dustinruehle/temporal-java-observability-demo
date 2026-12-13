package com.example.temporal.observability;

import io.temporal.workflow.WorkflowInterface;
import io.temporal.workflow.WorkflowMethod;

@WorkflowInterface
public interface ProcessPaymentWorkflow {
  @WorkflowMethod
  String run(OrderRequest request);
}

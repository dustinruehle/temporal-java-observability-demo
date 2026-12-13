package com.example.temporal.observability;

import io.temporal.workflow.WorkflowInterface;
import io.temporal.workflow.WorkflowMethod;

@WorkflowInterface
public interface ShipOrderWorkflow {
  @WorkflowMethod
  String run(OrderRequest request);
}

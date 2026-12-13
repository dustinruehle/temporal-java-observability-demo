package com.example.temporal.observability;

import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowClientOptions;
import io.temporal.client.WorkflowOptions;
import io.temporal.serviceclient.WorkflowServiceStubs;
import io.temporal.serviceclient.WorkflowServiceStubsOptions;
import java.util.UUID;

/**
 * Starts demo Workflows. Usage: starter [count] [failEvery] [bugEvery]. With the defaults (10, 3,
 * 0), every third ProcessPayment run fails and every ShipOrder run completes. With bugEvery set,
 * every Nth ShipOrder run hits a code bug: its Workflow Task fails and the run gets stuck.
 */
public class Starter {
  public static void main(String[] args) {
    int count = args.length > 0 ? Integer.parseInt(args[0]) : 10;
    int failEvery = args.length > 1 ? Integer.parseInt(args[1]) : 3;
    int bugEvery = args.length > 2 ? Integer.parseInt(args[2]) : 0;

    WorkflowServiceStubs service =
        WorkflowServiceStubs.newServiceStubs(
            WorkflowServiceStubsOptions.newBuilder().setTarget(Config.ADDRESS).build());
    WorkflowClient client =
        WorkflowClient.newInstance(
            service, WorkflowClientOptions.newBuilder().setNamespace(Config.NAMESPACE).build());

    String batch = UUID.randomUUID().toString().substring(0, 8);
    int failing = 0;
    int stuck = 0;
    for (int i = 1; i <= count; i++) {
      String orderId = "order-" + batch + "-" + i;
      boolean fail = failEvery > 0 && i % failEvery == 0;
      boolean bug = bugEvery > 0 && i % bugEvery == 0;
      if (fail) {
        failing++;
      }
      if (bug) {
        stuck++;
      }
      ProcessPaymentWorkflow payment =
          client.newWorkflowStub(
              ProcessPaymentWorkflow.class,
              WorkflowOptions.newBuilder()
                  .setTaskQueue(Config.TASK_QUEUE)
                  .setWorkflowId("payment-" + orderId)
                  .build());
      WorkflowClient.start(payment::run, new OrderRequest(orderId, fail, false));

      ShipOrderWorkflow ship =
          client.newWorkflowStub(
              ShipOrderWorkflow.class,
              WorkflowOptions.newBuilder()
                  .setTaskQueue(Config.TASK_QUEUE)
                  .setWorkflowId("ship-" + orderId)
                  .build());
      WorkflowClient.start(ship::run, new OrderRequest(orderId, false, bug));
    }
    System.out.printf(
        "Started %d ProcessPayment and %d ShipOrder Workflows (batch %s); %d payments will fail,"
            + " %d shipments will get stuck.%n",
        count, count, batch, failing, stuck);
    System.exit(0);
  }
}

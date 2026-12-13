package com.example.temporal.observability;

import io.temporal.failure.ApplicationFailure;

public class DemoActivitiesImpl implements DemoActivities {
  @Override
  public String chargeCard(OrderRequest request) {
    sleep(300);
    if (request.failPermanently) {
      throw ApplicationFailure.newNonRetryableFailure(
          "card declined for order " + request.orderId, "CardDeclined");
    }
    return "charged " + request.orderId;
  }

  @Override
  public String createLabel(OrderRequest request) {
    sleep(200);
    return "label for " + request.orderId;
  }

  private static void sleep(long millis) {
    try {
      Thread.sleep(millis);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }
}

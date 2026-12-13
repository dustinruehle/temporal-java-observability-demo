package com.example.temporal.observability;

import io.temporal.activity.ActivityInterface;
import io.temporal.activity.ActivityMethod;

@ActivityInterface
public interface DemoActivities {
  @ActivityMethod
  String chargeCard(OrderRequest request);

  @ActivityMethod
  String createLabel(OrderRequest request);
}

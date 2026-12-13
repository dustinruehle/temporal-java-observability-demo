package com.example.temporal.observability;

/** Input for both demo Workflow Types. */
public class OrderRequest {
  public String orderId;
  /** ProcessPayment: the card is declined and the run fails. */
  public boolean failPermanently;
  /** ShipOrder: a bug in Workflow code fails the Workflow Task, and the run gets stuck. */
  public boolean simulateBug;

  public OrderRequest() {}

  public OrderRequest(String orderId, boolean failPermanently, boolean simulateBug) {
    this.orderId = orderId;
    this.failPermanently = failPermanently;
    this.simulateBug = simulateBug;
  }
}

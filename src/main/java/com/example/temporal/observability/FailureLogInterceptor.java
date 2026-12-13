package com.example.temporal.observability;

import io.temporal.common.interceptors.WorkerInterceptorBase;
import io.temporal.common.interceptors.WorkflowInboundCallsInterceptor;
import io.temporal.common.interceptors.WorkflowInboundCallsInterceptorBase;
import io.temporal.failure.ApplicationErrorCategory;
import io.temporal.failure.ApplicationFailure;
import io.temporal.failure.CanceledFailure;
import io.temporal.failure.TemporalFailure;
import io.temporal.workflow.Workflow;
import org.slf4j.Logger;

/**
 * Logs one line for each failed Workflow Execution. Delivery is at least once: if the final
 * Workflow Task is retried, the line can repeat, so dedupe on RunId. Runs that time out or are
 * terminated close on the server and never reach this code. The SDK adds WorkflowId, RunId,
 * WorkflowType, TaskQueue and Namespace to the logging MDC, so the line carries the exact
 * IDs that a metric can't.
 */
public class FailureLogInterceptor extends WorkerInterceptorBase {
  @Override
  public WorkflowInboundCallsInterceptor interceptWorkflow(WorkflowInboundCallsInterceptor next) {
    return new WorkflowInboundCallsInterceptorBase(next) {
      // Workflow.getLogger skips log calls during replay, so each failure logs once.
      private final Logger log = Workflow.getLogger("workflow.failures");

      @Override
      public WorkflowOutput execute(WorkflowInput input) {
        try {
          return super.execute(input);
        } catch (TemporalFailure e) {
          // TemporalFailure fails the run. Other exceptions fail the Workflow Task and retry.
          // Skip cancellation, and benign failures, which the SDK's failure metric skips too.
          boolean benign =
              e instanceof ApplicationFailure app
                  && app.getCategory() == ApplicationErrorCategory.BENIGN;
          if (!(e instanceof CanceledFailure) && !benign) {
            log.error(
                "workflow_failed failure={} cause={}", e.getClass().getSimpleName(), rootCause(e));
          }
          throw e;
        }
      }
    };
  }

  /** The innermost cause, for example "CardDeclined: card declined for order-...". */
  private static String rootCause(Throwable e) {
    Throwable root = e;
    while (root.getCause() != null) {
      root = root.getCause();
    }
    if (root instanceof ApplicationFailure app) {
      return app.getType() + ": " + app.getOriginalMessage();
    }
    if (root instanceof TemporalFailure failure) {
      return root.getClass().getSimpleName() + ": " + failure.getOriginalMessage();
    }
    return root.getClass().getSimpleName() + ": " + root.getMessage();
  }
}

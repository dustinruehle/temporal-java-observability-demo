# Temporal Java observability demo

Alert on failed [Workflows](https://docs.temporal.io/workflows) by [Workflow Type](https://docs.temporal.io/workflow-definition#workflow-type), go from an alert or a log line to the exact run, and watch [Worker](https://docs.temporal.io/workers) health. The demo uses a Java Worker, Prometheus and Grafana.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/architecture-dark.svg">
  <img alt="On your machine, (1) a Starter starts Workflows and (2) a Java Worker runs them against a local Temporal dev server or Temporal Cloud. (3) Prometheus scrapes the Worker's metrics and evaluates alert rules, and Grafana queries Prometheus. (4) The alert's runs_link opens the failed runs of that Workflow Type in the Web UI. (5) The run_link on each failure log line opens that one run." src="docs/architecture-light.svg">
</picture>

1. The **Starter** starts payment and shipping Workflows. Some payments fail on purpose.
2. The **Worker** runs them, serves [SDK metrics](https://docs.temporal.io/references/sdk-metrics) and JVM metrics, and logs one line per failed run with its [Workflow ID and Run ID](https://docs.temporal.io/workflow-execution/workflowid-runid) and a `run_link` to that run.
3. **Prometheus** scrapes the Worker and evaluates the alert rules. **Grafana** shows a dashboard.
4. An alert's `runs_link` opens the failed runs of that Workflow Type in the [Web UI](https://docs.temporal.io/web-ui).
5. A log line's `run_link` opens one exact run.

## Quick start

You need JDK 21 or later, the [Temporal CLI](https://docs.temporal.io/cli/setup-cli) and Docker with Docker Compose v2. The demo uses ports 7283, 8283, 9471, 19090 and 13000, so it doesn't collide with a dev server or Prometheus on the default ports.

1. From the repository root, copy the settings file and start Prometheus and Grafana. Until the Worker starts in step 2, `WorkerDown` shows as pending or firing; that's expected.

   ```bash
   cp .env.example .env
   docker compose -f observability/docker-compose.yml up -d
   ```

2. Start a [Temporal dev server](https://docs.temporal.io/cli/command-reference/server) in one terminal and the Worker in a second one. Both keep running. The Worker prints `Worker (PID ...) connected to local dev server at localhost:7283`.

   ```bash
   temporal server start-dev --port 7283 --ui-port 8283
   ```

   ```bash
   ./gradlew worker
   ```

3. In a third terminal, start 10 payment and 10 shipping Workflows. Every third payment fails.

   ```bash
   ./gradlew starter
   ```

   The [Starter](src/main/java/com/example/temporal/observability/Starter.java#L16-L18) takes `[count] [failEvery] [bugEvery]`, default `10 3 0`.

Within about 20 seconds, `WorkflowTypeFailing` fires for `ProcessPaymentWorkflow` at http://localhost:19090/alerts, and the Worker logs a `workflow_failed` line for each failed run. To run against [Temporal Cloud](https://docs.temporal.io/cloud) instead, see [Choose a local dev server or Temporal Cloud](#choose-a-local-dev-server-or-temporal-cloud).

## What each part shows

| Part | What you see | Code |
| --- | --- | --- |
| [1. Alert on a failing Workflow Type](#1-alert-on-a-failing-workflow-type) | `WorkflowTypeFailing` fires for one type; `runs_link` lists its failed runs | [Alert rule](observability/prometheus/rules/worker-alerts.yml#L12-L40), [metrics setup](src/main/java/com/example/temporal/observability/DemoWorker.java#L28-L56) |
| [2. Go from a log line to the exact run](#2-go-from-a-log-line-to-the-exact-run) | One log line per failed run, ending in a `run_link` to that run | [Interceptor](src/main/java/com/example/temporal/observability/FailureLogInterceptor.java#L30-L69), [log pattern](src/main/resources/logback.xml#L4) |
| [3. Catch a bug that blocks a run](#3-catch-a-bug-that-blocks-a-run) | `WorkflowTaskFailing` fires while the run stays `Running` | [Bug](src/main/java/com/example/temporal/observability/ShipOrderWorkflowImpl.java#L15-L19), [alert rule](observability/prometheus/rules/worker-alerts.yml#L47-L57) |
| [4. Crash a Worker](#4-crash-a-worker) | `WorkerDown`, a growing backlog, a stale heartbeat, then `WorkerRestarted` | [Alert rules](observability/prometheus/rules/worker-alerts.yml#L99-L113) |
| [Worker health dashboard](#worker-health-dashboard) | Failures by type, free slots, latency, heap and uptime in Grafana | [Dashboard](observability/grafana/dashboards/worker-overview.json) |
| [Local or Temporal Cloud](#choose-a-local-dev-server-or-temporal-cloud) | One setting, `DEMO_TARGET`, picks the target | [`Config.java`](src/main/java/com/example/temporal/observability/Config.java#L13-L34) |

## 1. Alert on a failing Workflow Type

**What it does.** `WorkflowTypeFailing` fires when `temporal_workflow_failed_total`, the SDK's failed-run counter labeled by `workflow_type`, goes up, so you learn which type is failing. Its `runs_link` annotation opens the Web UI filtered to that type's failed runs.

**Code.**

- [`DemoWorker.java` lines 28 to 56](src/main/java/com/example/temporal/observability/DemoWorker.java#L28-L56): a Micrometer Prometheus registry, the SDK metrics scope and the `/metrics` endpoint on port 9471.
- [`Starter.java` lines 31 to 32](src/main/java/com/example/temporal/observability/Starter.java#L31-L32): picks which payments fail.
- [`ProcessPaymentWorkflowImpl.java` lines 17 to 22](src/main/java/com/example/temporal/observability/ProcessPaymentWorkflowImpl.java#L17-L22) and [`DemoActivitiesImpl.java` lines 9 to 12](src/main/java/com/example/temporal/observability/DemoActivitiesImpl.java#L9-L12): a [non-retryable](https://docs.temporal.io/encyclopedia/retry-policies#non-retryable-errors) `CardDeclined` [Activity](https://docs.temporal.io/activities) failure fails the run.
- [`worker-alerts.yml` lines 12 to 40](observability/prometheus/rules/worker-alerts.yml#L12-L40): the rule and its `runs_link`.

**Try it.** After the [quick start](#quick-start):

1. Open http://localhost:19090/alerts. `WorkflowTypeFailing` fires for `ProcessPaymentWorkflow`. `ShipOrderWorkflow` doesn't fire.
2. Expand the alert and open its `runs_link`. The Web UI lists the failed `ProcessPaymentWorkflow` runs, newest first.

The same list from the CLI. The query is a [List Filter](https://docs.temporal.io/list-filter) on default [Search Attributes](https://docs.temporal.io/search-attribute):

```bash
temporal workflow list --address localhost:7283 \
  --query 'WorkflowType="ProcessPaymentWorkflow" AND TaskQueue="java-observability-demo" AND ExecutionStatus="Failed"'
```

The metric carries no Workflow IDs: a label per run would create a new time series for every run. For one exact run, use the log line in [part 2](#2-go-from-a-log-line-to-the-exact-run).

<details>
<summary>What this alert doesn't cover</summary>

- **Timeouts and terminations.** The Temporal Service closes those runs, so Workers never see them. Query `ExecutionStatus="TimedOut"` or `"Terminated"`. For timeouts, you can also alert on the Temporal Cloud metrics in [`cloud-alerts.yml`](observability/cloud/cloud-alerts.yml).
- **Bugs in Workflow code.** They fail the Workflow Task, not the run. See [part 3](#3-catch-a-bug-that-blocks-a-run).
- **`runs_link` has no time bound.** It lists every failed run of that type, newest first. Add a `CloseTime` filter for a window.
- **New counters.** A counter's first increment is easy to miss, because `increase()` needs two samples. The rule's comments explain how its second half catches it without firing for old failures. Replace `job="temporal-worker"` with your Workers' job label.

</details>

## 2. Go from a log line to the exact run

**What it does.** A [Worker interceptor](https://docs.temporal.io/develop/java/workers/interceptors#implement-a-worker-interceptor) writes one log line for each failed run. The line carries the run's Workflow ID and Run ID and ends with a `run_link` that opens that run in the Web UI.

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/failure-to-run-dark.svg">
  <img alt="A failed run takes two paths. (1) The SDK metric counts failures by Workflow Type, with no run IDs. (2) The Prometheus alert fires for that type, and its runs_link opens every failed run of that type. (3) The failure log line from FailureLogInterceptor carries the WorkflowId, RunId and run_link; search your logs for workflow_failed with the Workflow Type from the alert. (4) The run_link opens that one run in the Web UI." src="docs/failure-to-run-light.svg">
</picture>

**Code.**

- [`FailureLogInterceptor.java` lines 30 to 49](src/main/java/com/example/temporal/observability/FailureLogInterceptor.java#L30-L49): catches the failure that ends the run and logs `workflow_failed` with the failure, its root cause and `run_link`.
- [`FailureLogInterceptor.java` lines 58 to 69](src/main/java/com/example/temporal/observability/FailureLogInterceptor.java#L58-L69): builds `run_link` from the Namespace, Workflow ID and Run ID.
- [`DemoWorker.java` lines 61 to 66](src/main/java/com/example/temporal/observability/DemoWorker.java#L61-L66): registers the interceptor on the Worker factory.
- [`logback.xml` line 4](src/main/resources/logback.xml#L4): prints the `WorkflowId`, `RunId`, `WorkflowType` and `TaskQueue` that the SDK puts in the [logging](https://docs.temporal.io/develop/java/platform/observability#logging) context (MDC).

**Try it.** After the [quick start](#quick-start), find a `workflow_failed` line in the Worker's output and open its `run_link`. The Web UI opens that run's [Event History](https://docs.temporal.io/encyclopedia/event-history) with the `CardDeclined` failure.

```text
18:43:40.502 ERROR workflow.failures WorkflowId=payment-order-facf3887-6 RunId=01a286d1-b48c-70b3-84c7-743d485b3466 WorkflowType=ProcessPaymentWorkflow TaskQueue=java-observability-demo | workflow_failed failure=ActivityFailure cause=CardDeclined: card declined for order order-facf3887-6 run_link=http://localhost:8283/namespaces/default/workflows/payment-order-facf3887-6/01a286d1-b48c-70b3-84c7-743d485b3466/history
```

In production, ship these lines to your log platform. When `WorkflowTypeFailing` fires, search for `workflow_failed` with the `WorkflowType` from the alert, then open a line's `run_link`.

<details>
<summary>Notes on the interceptor</summary>

- **Which UI.** A Namespace name with a dot is a Temporal Cloud Namespace, so `run_link` opens https://cloud.temporal.io. Otherwise it opens `LOCAL_TEMPORAL_UI` (default http://localhost:8283). The alert's `runs_link` uses the same rule.
- **At least once.** If the final Workflow Task is retried, the line can repeat. Dedupe on `RunId`.
- **Replay.** By default, `Workflow.getLogger` skips log calls during replay, so a replay doesn't repeat the line.
- **Skipped failures.** The interceptor skips cancellations and benign failures, as the SDK's failure metric does.
- **Your own UI.** For a self-hosted Temporal Service, set `LOCAL_TEMPORAL_UI` to your Web UI's address, and change the base URLs in the alert rules' `runs_link`. If your self-hosted Namespace names contain a dot, replace the dot check too.
- **Fail-Workflow exception types.** If you set `FailWorkflowExceptionTypes` in `WorkflowImplementationOptions`, those exceptions fail the run; catch them in the interceptor too.
- **Spring Boot.** Declare the interceptor as a `WorkerInterceptor` bean and the Temporal Spring Boot starter registers it.
- **Experimental API.** `WorkerInterceptor` is marked `@Experimental` in the Java SDK.

</details>

## 3. Catch a bug that blocks a run

**What it does.** A `NullPointerException` or other exception that isn't a `TemporalFailure` fails the [Workflow Task](https://docs.temporal.io/tasks#workflow-task-failures-vs-execution-failures), not the run. So does a [non-determinism error](https://docs.temporal.io/workflow-definition#deterministic-constraints). The Temporal Service retries the task and the run stays `Running`, so only `WorkflowTaskFailing` catches it.

**Code.**

- [`ShipOrderWorkflowImpl.java` lines 15 to 19](src/main/java/com/example/temporal/observability/ShipOrderWorkflowImpl.java#L15-L19): throws an `IllegalStateException` when the Starter asks for a bug.
- [`Starter.java` lines 31 to 32](src/main/java/com/example/temporal/observability/Starter.java#L31-L32): picks which shipments hit the bug.
- [`worker-alerts.yml` lines 47 to 57](observability/prometheus/rules/worker-alerts.yml#L47-L57): alerts on `temporal_workflow_task_execution_failed_total` by `failure_reason`.

**Try it.**

1. Start 2 of each Workflow, with no payment failures, where every shipment hits the bug:

   ```bash
   ./gradlew starter --args="2 0 1"
   ```

2. Watch the signals:
   - Prometheus: `WorkflowTaskFailing` fires for `ShipOrderWorkflow` with `failure_reason="WorkflowError"`. Its `runs_link` opens the running `ShipOrderWorkflow` runs.
   - Web UI: after five failed attempts (about a minute), the [**Task Failures**](https://docs.temporal.io/web-ui#task-failures-view) saved view lists the stuck runs.
   - Worker log: a `Workflow task processing failure` WARN with the `WorkflowId`, `RunId` and stack trace.

3. Terminate the stuck runs:

   ```bash
   temporal workflow terminate --address localhost:7283 --yes \
     --query 'WorkflowType="ShipOrderWorkflow" AND TaskQueue="java-observability-demo" AND ExecutionStatus="Running"' \
     --reason "demo cleanup"
   ```

## 4. Crash a Worker

**What it does.** When a Worker process dies, `WorkerDown` fires, work waits in the [Task Queue](https://docs.temporal.io/task-queue) backlog, and the Worker's [heartbeat](https://docs.temporal.io/cloud/worker-health#manage-worker-heartbeating) stops advancing. When the Worker starts again, `WorkerRestarted` fires.

**Code.**

- [`worker-alerts.yml` lines 99 to 113](observability/prometheus/rules/worker-alerts.yml#L99-L113): `WorkerDown` on Prometheus `up`, and `WorkerRestarted` on `process_start_time_seconds`.
- [`prometheus.yml` lines 10 to 12](observability/prometheus/prometheus.yml#L10-L12): the scrape job for the Worker.

**Try it.**

1. Find the PID in the Worker's output line that starts with `Worker (PID`, then stop the process without a clean shutdown:

   ```bash
   kill -9 <pid>
   ```

   Gradle reports `BUILD FAILED` with exit value 137, which is expected. `WorkflowTypeFailing` also resolves, because the Worker's series go stale.

2. Queue 3 of each Workflow, with no failures, while no Worker runs:

   ```bash
   ./gradlew starter --args="3 0"
   ```

3. Watch the signals:
   - Prometheus: `WorkerDown` fires after about 1 minute.
   - Backlog: run `temporal task-queue describe --address localhost:7283 --task-queue java-observability-demo`. `ApproximateBacklogCount` shows the queued tasks, and `ApproximateBacklogAge` grows ([CLI reference](https://docs.temporal.io/cli/command-reference/task-queue), [backlog](https://docs.temporal.io/cloud/worker-health#detect-task-backlog)).
   - Heartbeats: run `temporal worker list --address localhost:7283` ([CLI reference](https://docs.temporal.io/cli/command-reference/worker)). It still shows the stopped Worker as `Running`, its last reported status, but its `HeartbeatTime` stops advancing.

4. Start the Worker again with `./gradlew worker`. The backlog drains, `WorkerDown` resolves and `WorkerRestarted` fires.

<details>
<summary>More on heartbeats, schedule-to-start and Kubernetes</summary>

- **Heartbeats** are in Public Preview. Java SDK 1.35.0 or later and Python SDK 1.20.0 or later send them (other SDKs: [Manage Worker heartbeating](https://docs.temporal.io/cloud/worker-health#manage-worker-heartbeating)), every 60 seconds by default, so a heartbeat older than a few minutes means the process is gone.
- **Where to see them.** The Web UI's Workers page needs Temporal Cloud or Temporal Server 1.30 or later.
- **Listing Workers.** On Temporal Cloud, add `--query 'TaskQueue="java-observability-demo"'` to list only this demo's Workers.
- **Schedule-to-start.** The SDK records Workflow Task schedule-to-start latency when a Worker picks up a task, so it's empty while no Worker runs. After a restart, `WorkflowTaskScheduleToStartHigh` can go to pending. Backlog age is the signal for "no Worker is picking up work".
- **Kubernetes.** `WorkerDown` and `WorkerRestarted` assume one fixed scrape target. A replaced pod returns with a new `instance` label. Use the examples in [`kubernetes-alerts.yml`](observability/kubernetes/kubernetes-alerts.yml): available replicas below desired, container restarts, `OOMKilled` and memory near the limit.

</details>

## Worker health dashboard

Open http://localhost:13000/d/temporal-worker-demo to see firing alerts, failed and completed Workflows by Workflow Type, free Task [slots](https://docs.temporal.io/develop/worker-performance#slots), [schedule-to-start latency](https://docs.temporal.io/cloud/worker-health#schedule-to-start-latency), JVM heap, uptime and failed Workflow Tasks. The latency panel fills in after a second Starter run.

The dashboard is [`worker-overview.json`](observability/grafana/dashboards/worker-overview.json).

## Choose a local dev server or Temporal Cloud

One setting, `DEMO_TARGET` in `.env`, picks where the Worker and the Starter connect. [`Config.java` lines 13 to 34](src/main/java/com/example/temporal/observability/Config.java#L13-L34) reads it and builds the connection.

- `DEMO_TARGET=local` (the default) connects to a dev server at `localhost:7283`, [Namespace](https://docs.temporal.io/namespaces) `default`.
- `DEMO_TARGET=cloud` connects to Temporal Cloud over TLS with an API key ([API keys](https://docs.temporal.io/cloud/api-keys)).
  - Copy `TEMPORAL_ADDRESS` and `TEMPORAL_NAMESPACE` from your Namespace's page in the Cloud UI, and create `TEMPORAL_API_KEY` under API Keys.
  - Skip the dev server. Prometheus and Grafana still run locally and scrape your local Worker.
  - For mTLS instead of an API key, change `Config.serviceOptions()` to set an `SslContext`. See [Connect to Temporal Cloud](https://docs.temporal.io/develop/java/client/temporal-client#connect-to-temporal-cloud).

The Worker's first line says where it connected:

```text
Worker (PID 46456) connected to Temporal Cloud at <region>.<cloud>.api.temporal.io:7233 (Namespace <namespace>.<account-id>, Task Queue java-observability-demo). Metrics: http://localhost:9471/metrics
```

<details>
<summary>Run the CLI commands against Temporal Cloud</summary>

The commands in this guide use `--address localhost:7283` for the dev server. For Temporal Cloud, load `.env` into your shell and leave out `--address`. The CLI reads `TEMPORAL_ADDRESS`, `TEMPORAL_NAMESPACE` and `TEMPORAL_API_KEY` from the environment:

```bash
set -a; source .env; set +a
temporal workflow list --query 'TaskQueue="java-observability-demo"'
```

The demo's Workflows run in your Namespace. Their Workflow IDs carry a random batch ID, and the commands here filter on the demo's Task Queue, so they don't touch other Workflows there.

</details>

<details>
<summary>How Gradle reads .env</summary>

The `worker` and `starter` tasks in [`build.gradle`](build.gradle#L20-L53) load `.env` into the process environment. A variable set in your shell wins over the file, so `DEMO_TARGET=cloud ./gradlew worker` also works.

</details>

## Alert rules

The rules in [`worker-alerts.yml`](observability/prometheus/rules/worker-alerts.yml) start from [Alerting on Worker metrics](https://docs.temporal.io/best-practices/worker-alerting). Thresholds are low so the demo fires fast; tune them from your own baseline.

| Alert | Fires when |
| --- | --- |
| [`WorkflowTypeFailing`](observability/prometheus/rules/worker-alerts.yml#L12-L40) | A Workflow Type had a failed run in the last 5 minutes |
| [`WorkflowTaskFailing`](observability/prometheus/rules/worker-alerts.yml#L47-L57) | Workflow Tasks of a Workflow Type failed in the last 5 minutes, by `failure_reason`, such as `WorkflowError` (a bug) or `NonDeterminismError` |
| [`WorkflowTaskSlotsExhausted`](observability/prometheus/rules/worker-alerts.yml#L63-L69) | A Worker has had no free Task slots for 2 minutes |
| [`AllPollersDisconnected`](observability/prometheus/rules/worker-alerts.yml#L74-L80) | A Task Queue has had no Workflow or Activity pollers for 5 minutes, while some Worker still reports |
| [`WorkflowTaskScheduleToStartHigh`](observability/prometheus/rules/worker-alerts.yml#L82-L91) | Workflow Task schedule-to-start p99 has been above 5 seconds for 5 minutes |
| [`WorkerDown`](observability/prometheus/rules/worker-alerts.yml#L99-L105) | Prometheus can't scrape the Worker for 1 minute |
| [`WorkerRestarted`](observability/prometheus/rules/worker-alerts.yml#L108-L113) | The Worker process restarted in the last 15 minutes |
| [`WorkerHeapAfterGcHigh`](observability/prometheus/rules/worker-alerts.yml#L118-L126) | Old-generation heap after GC has been above 85% of its max for 10 minutes |

<details>
<summary>Notes on the rules</summary>

- **`AllPollersDisconnected`** comes from the Workers. When every Worker is gone, the series disappears and the rule can't fire: `WorkerDown` or the Cloud rule on tasks with no pollers covers that.
- **Heap isn't container memory.** The kernel kills a container on its resident memory: heap plus metaspace, thread stacks and direct buffers. With the default platform threads, each cached Workflow holds a Java thread.

</details>

<details>
<summary>Temporal Cloud service metrics</summary>

Temporal Cloud publishes service-side metrics through its [OpenMetrics endpoint](https://docs.temporal.io/cloud/metrics/openmetrics). The demo's Prometheus doesn't load these files:

- [`prometheus-cloud-scrape.yml`](observability/cloud/prometheus-cloud-scrape.yml) is a scrape job for `metrics.temporal.io`. It needs an API key from a Service Account with the Metrics Read-Only role.
- [`cloud-alerts.yml`](observability/cloud/cloud-alerts.yml) alerts on failed and timed-out Workflows by Workflow Type, backlog age, and tasks with no pollers.

Each Cloud metric has its own release stage: check `release_stage` from the [descriptors endpoint](https://docs.temporal.io/cloud/metrics/openmetrics/api-reference#list-metric-descriptors) before you depend on one.

</details>

<details>
<summary>Notes for your own Workers</summary>

- **Metric names.** The SDK adds the `temporal_` prefix. The Micrometer Prometheus registry adds `_total` to counters and `_seconds` to timers. The rules are written for Java with Micrometer: check the names other SDKs' exporters use before you reuse them.
- **Histogram series.** The Java SDK's Micrometer reporter publishes a full histogram for every timer, which adds bucket series per label set. Limit them with a Micrometer `MeterFilter` if series count matters for your metric store.
- **Other SDKs.** Core-based SDKs (Python, TypeScript, .NET, Ruby) report histograms in milliseconds by default. Go and Java report seconds. See [SDK metrics](https://docs.temporal.io/references/sdk-metrics).

</details>

## Stop the demo

1. Stop the Worker and the dev server with Ctrl+C. On Temporal Cloud, terminate any stuck `ShipOrderWorkflow` runs ([part 3](#3-catch-a-bug-that-blocks-a-run)).
2. Stop Prometheus and Grafana:

   ```bash
   docker compose -f observability/docker-compose.yml down
   ```

## Repository layout

Tested with Temporal CLI 1.10.2 and Java SDK 1.42.0.

| Path | What it holds |
| --- | --- |
| [`Config.java`](src/main/java/com/example/temporal/observability/Config.java) | Local or Temporal Cloud connection (`DEMO_TARGET`) |
| [`DemoWorker.java`](src/main/java/com/example/temporal/observability/DemoWorker.java) | Worker, interceptor registration and metrics endpoint |
| [`FailureLogInterceptor.java`](src/main/java/com/example/temporal/observability/FailureLogInterceptor.java) | One log line per failed run, with `run_link` |
| [`Starter.java`](src/main/java/com/example/temporal/observability/Starter.java) | Starts demo Workflows: `[count] [failEvery] [bugEvery]` |
| [`ProcessPaymentWorkflowImpl.java`](src/main/java/com/example/temporal/observability/ProcessPaymentWorkflowImpl.java), [`ShipOrderWorkflowImpl.java`](src/main/java/com/example/temporal/observability/ShipOrderWorkflowImpl.java) | The payment and shipping Workflows (interfaces in [`ProcessPaymentWorkflow.java`](src/main/java/com/example/temporal/observability/ProcessPaymentWorkflow.java) and [`ShipOrderWorkflow.java`](src/main/java/com/example/temporal/observability/ShipOrderWorkflow.java)) |
| [`DemoActivitiesImpl.java`](src/main/java/com/example/temporal/observability/DemoActivitiesImpl.java) | The Activities: charge a card, create a label (interface in [`DemoActivities.java`](src/main/java/com/example/temporal/observability/DemoActivities.java)) |
| [`OrderRequest.java`](src/main/java/com/example/temporal/observability/OrderRequest.java) | The Workflow input |
| [`observability/`](observability/) | Prometheus and Grafana (Docker Compose), alert rules, and Temporal Cloud and Kubernetes examples that the demo doesn't load |
| [`docs/`](docs/) | Diagrams |
| [`.env.example`](.env.example) | Settings: `DEMO_TARGET` and the Temporal Cloud connection |

## License

[MIT](LICENSE)

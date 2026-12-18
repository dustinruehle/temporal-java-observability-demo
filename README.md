# Temporal Java observability demo

Alert on failed Workflows by Workflow Type, find the exact runs, and watch Worker health, using a Java Worker, Prometheus and Grafana.

The Starter, one Java Worker, and Prometheus and Grafana in Docker run on your machine. The Worker connects to a local Temporal dev server by default, or to Temporal Cloud. One setting in `.env` picks the target: see [Choose a local dev server or Temporal Cloud](#choose-a-local-dev-server-or-temporal-cloud).

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/architecture-dark.svg">
  <img alt="On your machine, a Starter and a Java Worker connect to a local Temporal dev server or to Temporal Cloud. Prometheus scrapes the Worker's metrics and evaluates alert rules, Grafana queries Prometheus, and the alert's runs_link opens the failed runs in the Temporal Web UI." src="docs/architecture-light.svg">
</picture>

## What the demo answers

| Question | Signal | Where you see it |
| --- | --- | --- |
| Did a Workflow Type start failing? | `temporal_workflow_failed_total` by `workflow_type` (SDK metric) | Prometheus alert `WorkflowTypeFailing`, Grafana |
| Which runs failed? | Visibility query `WorkflowType="..." AND ExecutionStatus="Failed"`, and one log line per failed run with `WorkflowId`, `RunId` and a `run_link` to that run | The alert's `runs_link`, the Temporal CLI, Worker logs |
| Are Workers keeping up? | Free Task slots, pollers, Workflow Task schedule-to-start latency | Prometheus alerts, Grafana |
| Is a bug blocking runs? | `temporal_workflow_task_execution_failed_total` by `failure_reason` | Prometheus alert `WorkflowTaskFailing`, the Task Failures view |
| Did a Worker crash or restart? | Prometheus `up`, `process_start_time_seconds`, heap after GC | Alerts `WorkerDown`, `WorkerRestarted`, `WorkerHeapAfterGcHigh` |
| Is work waiting in the queue? | Task Queue backlog count and age | `temporal task-queue describe` |
| Which Workers are running? | Worker heartbeats (Public Preview) | `temporal worker list`, the Workers page in the Web UI |

## Requirements

- JDK 21 or later. The Gradle wrapper downloads Gradle.
- [Temporal CLI](https://docs.temporal.io/cli/setup-cli). Tested with 1.8.3.
- Docker with Docker Compose v2.
- For Temporal Cloud only: a Namespace and an [API key](https://docs.temporal.io/cloud/api-keys).

The demo uses ports 7283, 8283, 9471, 19090 and 13000, so it doesn't collide with a dev server or Prometheus on the default ports.

## Choose a local dev server or Temporal Cloud

1. Copy the example settings file. `.env` is gitignored.

   ```bash
   cp .env.example .env
   ```

2. Set `DEMO_TARGET` in `.env`:
   - `DEMO_TARGET=local` (the default) connects to a dev server at `localhost:7283`, Namespace `default`.
   - `DEMO_TARGET=cloud` connects to Temporal Cloud over TLS with an API key. Fill in `TEMPORAL_ADDRESS`, `TEMPORAL_NAMESPACE` and `TEMPORAL_API_KEY` from your Namespace's page in the Cloud UI.

   The Worker and the Starter read `.env` when you run them through Gradle. A variable set in your shell wins over the file, so `DEMO_TARGET=cloud ./gradlew worker` also works. The Worker's first line says where it connected:

   ```text
   Worker (PID 46456) connected to Temporal Cloud at <region>.<cloud>.api.temporal.io:7233 (Namespace <namespace>.<account-id>, Task Queue java-observability-demo)
   ```

3. Point the Temporal CLI at the same target. The commands in this guide use `--address localhost:7283` for the dev server. For Temporal Cloud, load `.env` into your shell and leave out `--address`; the CLI reads `TEMPORAL_ADDRESS`, `TEMPORAL_NAMESPACE` and `TEMPORAL_API_KEY` from the environment:

   ```bash
   set -a; source .env; set +a
   temporal workflow list --query 'TaskQueue="java-observability-demo"'
   ```

On Temporal Cloud, the demo's Workflows run in your Namespace. Its Workflow IDs carry a random batch ID, and the commands below filter on its Task Queue, so they don't touch other Workflows there. The alert's `runs_link` opens the Cloud UI when the Namespace name contains a dot, as Cloud Namespace names do.

## Run the demo

Run each command from the repository root. Use a separate terminal for each long-running process.

1. For `DEMO_TARGET=local`, start the Temporal dev server. Skip this step for Temporal Cloud.

   ```bash
   temporal server start-dev --port 7283 --ui-port 8283
   ```

2. Start Prometheus and Grafana:

   ```bash
   docker compose -f observability/docker-compose.yml up -d
   ```

3. Start the Worker. It prints its process ID (PID) and serves metrics at http://localhost:9471/metrics.

   ```bash
   ./gradlew worker
   ```

4. Start 10 `ProcessPaymentWorkflow` and 10 `ShipOrderWorkflow` runs. Every third payment fails with a non-retryable `CardDeclined` error.

   ```bash
   ./gradlew starter
   ```

   To change the counts, pass `--args="<count> <failEvery>"`, for example `./gradlew starter --args="20 4"`.

## Alert on a failing Workflow Type

1. Open the Prometheus alerts page at http://localhost:19090/alerts. Within about 20 seconds, `WorkflowTypeFailing` fires for `ProcessPaymentWorkflow`. `ShipOrderWorkflow` doesn't fire.
2. Expand the alert and open its `runs_link`. The Web UI lists the failed `ProcessPaymentWorkflow` runs, newest first.
3. Open the Grafana dashboard at http://localhost:13000/d/temporal-worker-demo. It shows firing alerts, failed and completed Workflows by Workflow Type, free slots, schedule-to-start latency, JVM heap, uptime and failed Workflow Tasks. The latency panel needs a second Starter run to show data, and it tops out at 30 seconds, the timer's largest bucket.

The metric tells you which Workflow Type failed. It doesn't carry Workflow IDs, because a label per run would create a new time series for every run. To get the exact runs, use the alert's link, the CLI or the logs:

```bash
temporal workflow list --address localhost:7283 \
  --query 'WorkflowType="ProcessPaymentWorkflow" AND TaskQueue="java-observability-demo" AND ExecutionStatus="Failed"'
```

The Worker writes one log line per failed run. The SDK puts `WorkflowId`, `RunId`, `WorkflowType` and `TaskQueue` in the logging context, and [`FailureLogInterceptor`](src/main/java/com/example/temporal/observability/FailureLogInterceptor.java) logs the failure. The line ends with `run_link`, which opens that run in the Web UI: on Temporal Cloud when the Namespace name contains a dot, as `runs_link` does, otherwise on the local UI (`LOCAL_TEMPORAL_UI`, default http://localhost:8283).

```text
19:05:58.435 ERROR workflow.failures WorkflowId=payment-order-1a2b3c4d-3 RunId=01a2... WorkflowType=ProcessPaymentWorkflow TaskQueue=java-observability-demo | workflow_failed failure=ActivityFailure cause=CardDeclined: card declined for order order-1a2b3c4d-3 run_link=http://localhost:8283/namespaces/default/workflows/payment-order-1a2b3c4d-3/01a2.../history
```

In production, ship these lines to your log platform and search for `workflow_failed` with the `WorkflowType` from the alert.

### What this alert doesn't cover

- **Timeouts and terminations.** The server closes those runs, so Workers never see them. Query `ExecutionStatus="TimedOut"` or `"Terminated"`, or alert on the Temporal Cloud metrics in [`cloud-alerts.yml`](observability/cloud/cloud-alerts.yml).
- **Bugs in Workflow code.** They fail the Workflow Task, not the run. See the next section.
- **Log delivery is at least once.** If the final Workflow Task is retried, the line can repeat. Dedupe on `RunId`.
- **`runs_link` has no time bound.** It lists every failed run of that type, newest first. Add a `CloseTime` filter for a window.

## Catch a bug that blocks a run

An exception in Workflow code that isn't a `TemporalFailure`, such as a `NullPointerException` or a non-determinism error, fails the Workflow Task. The SDK retries the task, and the run stays `Running`. `WorkflowTypeFailing` never fires for it.

1. Start shipments where every one hits a bug:

   ```bash
   ./gradlew starter --args="2 0 1"
   ```

2. Watch the signals:
   - Prometheus: `WorkflowTaskFailing` fires for `ShipOrderWorkflow` with `failure_reason="WorkflowError"`. Its `runs_link` opens the running `ShipOrderWorkflow` runs.
   - Web UI: after five failed attempts, about a minute, the **Task Failures** saved view lists the stuck runs.
   - Worker log: a `Workflow task processing failure` WARN with the `WorkflowId`, `RunId` and stack trace.

3. Terminate the stuck runs:

   ```bash
   temporal workflow terminate --address localhost:7283 --yes \
     --query 'WorkflowType="ShipOrderWorkflow" AND TaskQueue="java-observability-demo" AND ExecutionStatus="Running"' \
     --reason "demo cleanup"
   ```

## Crash a Worker

1. Find the PID in the Worker's first output line, then stop the process without a clean shutdown:

   ```bash
   kill -9 <pid>
   ```

   Gradle then reports `BUILD FAILED` with exit value 137. That's expected. `WorkflowTypeFailing` also resolves, because the Worker's series go stale. `WorkflowTaskFailing`, if you ran the bug step, stays until 5 minutes after the last failed task.

2. Queue work while no Worker runs:

   ```bash
   ./gradlew starter --args="3 0"
   ```

3. Watch the signals:
   - Prometheus: `WorkerDown` fires after about 1 minute.
   - Backlog: `temporal task-queue describe --address localhost:7283 --task-queue java-observability-demo` shows the queued tasks in `ApproximateBacklogCount`, and `ApproximateBacklogAge` growing.
   - Heartbeats: `temporal worker list --address localhost:7283` still shows the stopped Worker as `Running`, its last reported status, but its `HeartbeatTime` stops advancing. Read `HeartbeatTime` only. On the dev server, the `temporal-system` row is the server's own Worker. On Temporal Cloud, add `--query 'TaskQueue="java-observability-demo"'` to list only this demo's Workers.
   - Workers send a heartbeat every 60 seconds by default, so a heartbeat older than a few minutes means the process is gone.

4. Start the Worker again with `./gradlew worker`. The backlog drains, `WorkerDown` resolves and `WorkerRestarted` fires. `WorkflowTaskScheduleToStartHigh` can go to pending for a few minutes, because the queued Workflow Tasks waited while no Worker ran.

## Alert rules

The rules in [`worker-alerts.yml`](observability/prometheus/rules/worker-alerts.yml) follow [Alerting on Worker metrics](https://docs.temporal.io/best-practices/worker-alerting). Tune thresholds and durations from your own baseline.

| Alert | Fires when |
| --- | --- |
| `WorkflowTypeFailing` | A Workflow Type had a failed run in the last 5 minutes |
| `WorkflowTaskFailing` | Workflow Tasks of a Workflow Type failed in the last 5 minutes, by `failure_reason` (bug or non-determinism) |
| `WorkflowTaskSlotsExhausted` | A Worker has had no free Task slots for 2 minutes |
| `AllPollersDisconnected` | A Task Queue has had no Workflow or Activity pollers for 5 minutes, while some Worker still reports |
| `WorkflowTaskScheduleToStartHigh` | Workflow Task schedule-to-start p99 has been above 5 seconds for 5 minutes |
| `WorkerDown` | Prometheus can't scrape the Worker for 1 minute |
| `WorkerRestarted` | The Worker process restarted in the last 15 minutes |
| `WorkerHeapAfterGcHigh` | Old-generation heap after GC has been above 85% of its max for 10 minutes |

- **New counters.** The SDK creates a counter on its first increment, and `increase()` needs two samples. The second half of `WorkflowTypeFailing` catches a series that's new in the last 5 minutes. It only counts as new if Prometheus scraped that Worker successfully 5 minutes ago or the Worker started in the last 10 minutes, so a Prometheus restart or a failed scrape doesn't replay old failures. Replace `job="temporal-worker"` with your Workers' job label.
- **`AllPollersDisconnected`** comes from the Workers. When every Worker is gone, the series disappears and the rule can't fire: `WorkerDown` or the Cloud rule on tasks with no pollers covers that.
- **`WorkerDown` and `WorkerRestarted`** fit one fixed scrape target. On Kubernetes, a replaced pod leaves service discovery and returns with a new `instance` label. Use the examples in [`kubernetes-alerts.yml`](observability/kubernetes/kubernetes-alerts.yml): available replicas below desired, container restarts, `OOMKilled` and container memory near its limit.
- **Heap isn't container memory.** The kernel kills a container on its resident memory: heap plus metaspace, thread stacks and direct buffers. In Java, each cached Workflow holds a thread.

## Use it with Temporal Cloud

Worker-side signals work the same way against Temporal Cloud: your Workers emit SDK metrics, and your own Prometheus or agent scrapes them. To run this demo's Worker against Temporal Cloud, set `DEMO_TARGET=cloud` ([Choose a local dev server or Temporal Cloud](#choose-a-local-dev-server-or-temporal-cloud)). [`Config.java`](src/main/java/com/example/temporal/observability/Config.java) shows the API key connection. For mTLS, see [Connect to Temporal Cloud](https://docs.temporal.io/develop/java/client/temporal-client#connect-to-temporal-cloud).

Temporal Cloud also publishes service-side metrics through its [OpenMetrics endpoint](https://docs.temporal.io/cloud/metrics/openmetrics):

- [`observability/cloud/prometheus-cloud-scrape.yml`](observability/cloud/prometheus-cloud-scrape.yml) is a scrape job for `metrics.temporal.io`. It needs an API key from a Service Account with the Metrics Read-Only role.
- [`observability/cloud/cloud-alerts.yml`](observability/cloud/cloud-alerts.yml) alerts on failed and timed-out Workflows by Workflow Type, backlog age, and tasks with no pollers.

Each Cloud metric has its own release stage: check `release_stage` from the [descriptors endpoint](https://docs.temporal.io/cloud/metrics/openmetrics/api-reference#list-metric-descriptors) before you depend on one. The demo's Prometheus doesn't load these files.

## Notes for your own Workers

- **Metric names.** The SDK adds the `temporal_` prefix. The Micrometer Prometheus registry adds `_total` to counters and `_seconds` to timers. The rules are written for Java with Micrometer: check the names other SDKs' exporters use before you reuse them.
- **Histogram series.** The Java SDK's Micrometer reporter publishes a full histogram for every timer, which adds bucket series per label set. Limit them with a Micrometer `MeterFilter` if your metric store charges by series.
- **Java SDK 1.42.0** adds a `worker_commands` label to standard RPC metrics. If you upgrade, update Prometheus queries that rely on exact RPC metric label sets.
- **Other SDKs.** Core-based SDKs (Python, TypeScript, .NET, Ruby) report histograms in milliseconds by default. Go and Java report seconds. See [SDK metrics](https://docs.temporal.io/references/sdk-metrics).
- **Worker heartbeats** are in Public Preview. Java SDK 1.35.0 or later and Python SDK 1.20.0 or later send them. The Workers page is in Temporal Cloud, and a self-hosted Temporal Service needs Server 1.30 or later.
- **Interceptors.** `WorkerInterceptor` is marked `@Experimental` in the Java SDK. The interceptor skips cancellations and benign failures, as the SDK's failure metric does.

## Stop the demo

1. Stop the Worker and the dev server with Ctrl+C. On Temporal Cloud, terminate any stuck `ShipOrderWorkflow` runs ([Catch a bug that blocks a run](#catch-a-bug-that-blocks-a-run)).
2. Stop Prometheus and Grafana:

   ```bash
   docker compose -f observability/docker-compose.yml down
   ```

## Repository layout

```text
src/main/java/com/example/temporal/observability/
  Config.java                  Local or Temporal Cloud connection (DEMO_TARGET)
  DemoWorker.java              Worker and metrics endpoint
  Starter.java                 Starts demo Workflows
  FailureLogInterceptor.java   One log line per failed run
  *Workflow*.java, DemoActivities*.java
observability/
  docker-compose.yml           Prometheus and Grafana
  prometheus/                  Scrape config and alert rules
  grafana/                     Data source and dashboard
  cloud/                       Temporal Cloud examples (not used locally)
  kubernetes/                  Kubernetes Worker rules (not used locally)
docs/                          Diagrams
.env.example                   Settings: DEMO_TARGET and Temporal Cloud connection
```

## License

[MIT](LICENSE)

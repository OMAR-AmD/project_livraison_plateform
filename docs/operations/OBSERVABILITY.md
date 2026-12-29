# Observability (metrics, correlation, alerting)

## Metrics endpoint

The backend exposes Spring Boot Actuator + Micrometer Prometheus on a
**separate management port** (`MANAGEMENT_PORT`, default **9090**), so the
scrape endpoint is not mixed with the public API:

- `http://backend:9090/actuator/prometheus` — Prometheus text format
- `http://backend:9090/actuator/health` — liveness of the app context
- `http://localhost:8080/api/v1/health` — existing public health (status,
  loaded model, tree count; used by CI and local probes)

`docker-compose.yml` publishes the management port on host loopback only
(`127.0.0.1:9090:9090`). It is not exposed publicly: scrape it from the private
Docker network or a local Prometheus instance; never publish it to the internet.
The backend container healthcheck now probes `GET /api/v1/health` with
`curl -fsS`, so a container is healthy only after Flyway, the datasource and the
model context are ready. Postgres/Redis/OSRM/InfluxDB host ports are loopback
bound; InfluxDB ingestion is opt-in (`INFLUX_ENABLED=false` by default).

**Access control.** `ManagementSecurityConfig` is ordered before the API chain
and matches only `/actuator/**` (permit-all for scrapes/probes); every `/api/**`
route keeps the normal JWT + ABAC chain. Only `health`, `info` and `prometheus`
are exposed (other endpoints such as `/actuator/env` return 404), and the API
port 8080 does not map `/actuator/**` at all. Verified live: management health
200, Prometheus 200 (~53 KB), `/actuator/env` 404, `/actuator/prometheus` on
8080 404.

Useful metrics (all provided by Micrometer once Actuator is on the classpath):

- `http_server_requests_seconds_{count,sum,bucket}` by `uri`, `method`, `status`
- `jvm_memory_used_bytes{area="heap"}` / `jvm_memory_max_bytes`
- `hikaricp_connections_active`, `hikaricp_connections_pending` (Postgres pool)
- `process_cpu_usage`, `system_cpu_usage`, `jvm_gc_pause_seconds`
- `logback_events_total` by level

## Request correlation (`X-Request-Id`)

`RequestIdFilter` (highest precedence, before security) accepts a safe
`X-Request-Id` header (`[A-Za-z0-9._-]{1,64}`) or generates a UUID, echoes it
in the response and puts it in the SLF4J MDC under `requestId`. The log pattern
includes `[%X{requestId:-}]`, so one admin action can be followed through
controller, service and repository logs. It is also returned to the frontend so
a bug report can carry the id.

## Prometheus + alert rules

`infra/monitoring/prometheus.yml` scrapes `backend:9090/actuator/prometheus`
every 15 s; `infra/monitoring/alerts.yml` ships four example rules:

| Alert | Condition | Why |
|---|---|---|
| `BackendDown` | `up == 0` for 1 min | scrape endpoint unreachable |
| `High5xxRate` | >5% of requests 5xx for 5 min | server faults, correlate via request id |
| `HighApiLatencyP95` | p95 > 1 s for 10 min | OSRM/Postgres/Redis saturation |
| `JvmHeapPressure` | heap > 85% for 10 min | in-process model + traffic |

Run Prometheus on the compose network (e.g. `prom/prometheus` mounted with
those two files; not part of the default stack to keep the local demo light).

## Dependency-free watchdog

`scripts/health_alert.py` checks `GET /api/v1/health` (status UP, model loaded,
positive tree count) and optionally `/actuator/health`, prints an alert and
POSTs a Slack-compatible webhook when failing. Exit code 1 on failure; wire it
to cron / Task Scheduler / a GitHub Actions schedule when Prometheus is not
deployed.

## Remaining limit: single instance

The platform is still a single backend instance. Three pieces of state are
in-process and block naive horizontal scaling:

1. `TrajectoryFraudService.RunState` (per-delivery last position, stall timer,
   consecutive flags) — needed across broadcasts; would move to Redis or a
   sticky-session load balancer.
2. `NotificationService` SSE emitters (one in-memory stream per connected user;
   there is no WebSocket broker) — multiple instances would need a shared
   pub/sub relay or sticky sessions for the notification stream.
3. Login rate-limit window is per-process (handover-code counters are already
   shared in Redis).

JWT is stateless, Postgres/Redis/Influx/Mosquitto are shared services, so a
follow-up can move (1) and (3) to Redis and put (2) behind a shared relay. Until
then: one instance, with the load numbers in `LOAD_TEST.md` as the baseline.

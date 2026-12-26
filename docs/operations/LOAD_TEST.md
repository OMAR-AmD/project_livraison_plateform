# Load test + VPS decision

Board task #8. The goal is twofold: know roughly where the single-instance
stack saturates, and decide between staying on the free tier (Render) or moving
to a small VPS if the project continues past the academic defence.

## What was measured

`scripts/load_test.py` (Python stdlib, no dependencies) with 8 concurrent
threads for 10 seconds against the full local Docker stack (Spring Boot +
Postgres + Redis + OSRM), on the development laptop:

```powershell
python scripts/load_test.py --threads 8 --duration 10 --out docs/operations/load-test-local.json
```

Read mix, weighted like the admin dashboard: `GET /health` (unauthenticated),
`GET /admin/deliveries` (JWT + Postgres), `GET /admin/deliveries/fraud-trails`
(JWT + Redis). Each call opens a fresh HTTP connection, so keep-alive gains are
**not** included — the numbers are conservative.

| Endpoint | Requests | p50 | p95 | p99 | Errors |
|---|---:|---:|---:|---:|---:|
| `GET /health` | 3,951 | 4.3 ms | 11.5 ms | 19.5 ms | 0 |
| `GET /admin/deliveries/fraud-trails` | 2,649 | 5.6 ms | 14.9 ms | 21.6 ms | 0 |
| `GET /admin/deliveries` | 5,170 | 6.4 ms | 16.9 ms | 23.9 ms | 0 |
| **Total** | **11,770** | — | — | — | **0** |

Throughput: **1,175 requests/second**, zero errors. Raw JSON:
`docs/operations/load-test-local.json`.

## What this does and does not prove

- **Covered:** authenticated read paths (Postgres list query, Redis trail
  scan), JSON serialization, Spring Security filter chain + ABAC policy,
  connection pool under concurrent reads.
- **Not covered yet:** GPS broadcast write path (`PATCH …/location` — Redis
  writes + model scoring + InfluxDB write), WebSocket fan-out to map viewers,
  SSE notification streams, OSRM route calls, and multi-client JVM heap under
  sustained write load. The probe is a read-path baseline, deliberately
  non-destructive against demo data.
- Loopback latency is lower than a real network round-trip from a browser.

## VPS decision

**Stay on the free tier for the academic demo and portfolio period. Move to a
small VPS when a real pilot starts — i.e. when at least one of these is true:**

1. **Real users / real couriers:** persistent availability, no cold-start on
   the free instance, and disk that survives redeploys (Postgres + OSRM map
   data are local volumes).
2. **Always-on infrastructure is needed:** the full stack now includes
   InfluxDB (GPS time series), Mosquitto (MQTT broker) and optionally Keycloak.
   A free web tier hosts the JVM app, not five extra stateful services; a
   single VPS can run the whole `docker compose` stack.
3. **Routing must be self-hosted:** OSRM with the Casablanca map (~240 MB) is
   local-Docker only; the public router is a rate-limited fallback, not an SLA.

**Recommended target if the pilot happens:** a small Linux VPS with **4 GB RAM
and 2 vCPU** (roughly €12–24/month), running the compose stack; 4 GB covers
JVM (~1–1.5 GB heap), Postgres, OSRM (map loaded in memory), Redis, InfluxDB
and Mosquitto with headroom. If budget allows, split Postgres (and the OSRM
data) onto a second box or managed Postgres so a JVM restart never risks
writes. Not needed before load numbers on the write path exist; the read-path
probe above shows the backend itself is far from being the bottleneck at the
scale of a pilot.

## Next measurements (when the write path matters)

- Add a broadcast mode to `scripts/load_test.py`: N couriers sending one
  `PATCH …/location` every 10 s (the production cadence), checking p95 of the
  broadcast, JVM heap (model scoring is in-process), Redis memory and Influx
  write latency.
- Measure WebSocket fan-out: M simultaneous viewers on one delivery's map.
- Re-run behind Render/VPS with a real network round-trip, not loopback.

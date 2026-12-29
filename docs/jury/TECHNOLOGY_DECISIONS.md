# Technology decisions — jury page

> **Not proven optimal.** This stack was chosen for explicit constraints
> (solo/small team, 3–4 day hardening window, local-first laptop demo, no ops
> budget). We measured the **critical paths** and list the alternatives and
> limits below. Where an alternative was **not** benchmarked, we say so and do
> not claim the current choice is universally optimal.

Measurements: development laptop, Docker Desktop, local stack, 26–28 Dec 2026.
They are **indicative single-machine samples**, not production SLAs.

## 1. Constraints that drove the choices

| Constraint | Consequence |
|---|---|
| One developer / short deadline | Modular monolith, Docker Compose, one relational DB, minimal moving parts |
| Local-first, demo must survive poor internet | Self-hosted OSRM + PostgreSQL + Redis; mock payment; coordinate fallback when Nominatim is unavailable |
| AI must be explainable and auditable | 120-tree Random Forest exported as JSON, evaluated in Java; Python↔Java parity test; no black-box model server |
| Security / enterprise topics expected by the jury | JWT + ABAC, optional Keycloak/OIDC, MQTT/TLS with per-courier ACL, HMAC seal chain |
| No managed-cloud dependency | Deploy self-hosted with Docker Compose; no vendor-specific blueprint or external service needed; 4 GB VPS is the realistic pilot target |

## 2. What was measured (and how)

| Measurement | Result | Method / source |
|---|---|---|
| Model scoring latency | **23 µs per fix**, ~43,450 scores/s (single thread) | 500,000 `TrajectoryFraudModel.score` calls after 20,000 warm-up, JDK 21, 8-feature vectors from the parity fixture; ad-hoc micro-benchmark, not JMH |
| Model cold load | **~552 ms** | `TrajectoryFraudModel.load()` on the 1.5 MB gzipped JSON artifact (120 trees) |
| Java ↔ Python parity | worst difference **2.2e-16** | `TrajectoryFraudModelTest` on 200 vectors |
| Read API load | **1,175 req/s**, p95 **11.5–16.9 ms**, 0 errors | `docs/operations/LOAD_TEST.md` (8 threads, 10 s, local stack) |
| InfluxDB write probe | **1,053.7 points/s**, p95 **16.2 ms**, 0 errors | `docs/operations/LOAD_TEST.md` / `load_write_test.py` (400 points) |
| Idle RAM (`docker stats`) | **~1.6 GiB total**: OSRM 777 MiB, backend 685 MiB, InfluxDB 88 MiB, PostgreSQL 60 MiB, frontend 34 MiB, Redis 15 MiB, Mosquitto 6.5 MiB | One snapshot while stack is idle |
| Image sizes | backend **707 MB**, frontend **225 MB**, pgvector **612 MB**, InfluxDB **553 MB**, Keycloak **691 MB** (optional), Mosquitto **42 MB**, OSRM **151 MB** | `docker images` |
| Frontend payload | first-load JS **88–124 kB** per route | `npm run build` output |
| Quality gates | **279 backend tests**, auth E2E **15/15**, 4 CI jobs green | Local run + GitHub Actions |
| AI quality (synthetic labels) | noisy holdout **P 0.647 / R 0.530 / F1 0.583**; run rule **TPR 81.6% / FPR 9.5%**; base-rate precision **8.0%** at 1% prevalence | `ml/MODEL_V2.md`, `ml/*.json` |
| Field data | **0/150 real runs** | `field_runs` table; pilot protocol ready |

## 3. Decision matrix

| Layer | Chosen | Alternatives | Verdict / evidence | Revisit when |
|---|---|---|---|---|
| Architecture | Modular monolith (single JVM) | Microservices | **Fits constraints.** Measured footprint ~1.6 GiB; one deploy, one transaction boundary; no team to own many services | Multiple teams or independent scaling needs |
| Backend | Java 17 + Spring Boot 3.4.1 | FastAPI, NestJS, Django | **Fits constraints.** In-process Java model, OR-Tools Java API, Spring Security/Actuator. Not benchmarked against FastAPI/NestJS | Team/stack mandate changes |
| Relational DB | PostgreSQL 15 | MySQL, SQLite | **Strong.** One DB covers relational data + pgvector; read load p95 ≤16.9 ms | Never for this scope |
| Vector store | pgvector in Postgres | Qdrant, Weaviate, in-memory | **Pragmatic.** ~15 FAQ chunks do not justify another service | Corpus grows to many thousands of chunks |
| Cache / live state | Redis 7 | In-memory map, Memcached | **Justified.** 30 s TTL positions, score trails, atomic handover counters; 15 MiB RAM | Single-instance only; move login limiter/run state to Redis for scale-out |
| Time series | InfluxDB 2 (optional, off by default) | TimescaleDB, partitioned Postgres table | **Most debatable service.** Ingest measured 1,053.7 pts/s, far above pilot cadence; costs 553 MB image + 88 MiB RAM and one more service. Ingestion is now opt-in; when enabled it stores raw unsnapped GPS without consent/purge (privacy debt) | Before a real pilot, benchmark Influx vs Timescale/Postgres at expected volume; gate/snap/retain or drop Influx if simplicity wins |
| Courier telemetry | Mosquitto 2 MQTT/TLS (optional) | HTTP only | **Defensible if demonstrated.** Decoupled topics, QoS, TLS, per-courier ACL; only 42 MB image / 6.5 MiB RAM | Remove if never used in the pilot |
| Routing | OSRM (MLD, self-hosted) | GraphHopper, Valhalla, public OSRM | **Good default.** Fast route/table calls; 777 MiB RAM is the largest idle consumer (map in memory). **Not benchmarked** against GraphHopper/Valhalla on the same map | JVM-only operations or richer costing needed |
| VRP | OR-Tools | Nearest-neighbour + 2-opt | **Good default.** Time-window routing; native dependency contributes to backend image size. Not benchmarked against a heuristic for ≤5 stops | Image/startup budget or tiny stop counts |
| Auth | Local JWT + optional Keycloak 26 (PKCE, RP logout) | Auth0, Clerk, Keycloak-only | **Reasonable.** Local mode keeps demo self-contained; Keycloak optional shows standards. Keycloak image 691 MB, so keeping it opt-in is right | Enterprise SSO / external users |
| Model family | Random Forest v2 (120 trees) | XGBoost/LightGBM, logistic regression, Isolation Forest | RF beats Isolation Forest/speed rule on the existing synthetic benchmark (v1 relative test); v2 improves noisy holdout. **Gradient boosting not benchmarked** | Field labels exist → compare on the same leak-free split |
| Model runtime | JSON trees evaluated in Java | Python sidecar, ONNX Runtime, PMML | **Justified by measurement:** 23 µs/fix, 552 ms load, 2.2e-16 parity; no extra service/network hop | Model family/size grows beyond pure trees |
| Frontend | Next.js 14 + React 18 | Vite SPA, Remix, Next 15/16 | **Good enough.** Rewrites hide backend/OSRM, CSP headers, standalone image; bundle 88–124 kB first load. **Not Lighthouse-benchmarked** against Vite | Security upgrade window after exam |
| Language | JavaScript + JSDoc | TypeScript | **Known debt.** Fewer compile-time checks; migration too risky before exam | Post-exam: TS or shared API types/OpenAPI |
| Live positions | REST polling every ~2 s | SSE/WebSocket push | **Justified at pilot scale:** 1,175 req/s read capacity vs ~50 req/s for 100 viewers at 2 s polling; no dead WebSocket broker | High viewer fan-out → SSE location stream via Redis pub/sub |
| Notifications | SSE with `fetch()` + Bearer header | WebSocket, polling | Good; token never in URL; in-memory emitters are a single-instance limit | Multiple instances → shared relay |
| Maps / geocoding | Leaflet + OSM raster + Nominatim | MapLibre vector tiles, keyed providers, self-hosted tiles | No API key, lightweight; **external dependency** mitigated by coordinate fallback and the offline runbook | Production → self-hosted tiles/Nominatim or vector basemap |
| Migrations / observability | Flyway + Actuator/Prometheus + `X-Request-Id` | Liquibase, OpenTelemetry stack | **Right-sized.** One JVM = metrics + correlated logs + alert rules are enough; no distributed tracing needed | Services multiply → OpenTelemetry |
| Orchestration | Docker Compose (self-hosted / VPS) | Kubernetes, Terraform, managed PaaS | Compose is right for one host; no cloud-vendor dependency. ~1.6 GiB idle supports the 4 GB VPS recommendation in `LOAD_TEST.md` | Real pilot → small VPS with backups/TLS |
| CI / tests | JUnit + Playwright auth E2E (mocked) + container build | Testcontainers, real-stack E2E in CI, mutation in CI | Solid gates (279 tests, 4 jobs), but auth E2E mocks the API and demo rehearsals are manual | Add full-stack E2E + contract tests |

## 4. Not benchmarked — do not claim optimality

- Next.js vs Vite/Remix (bundle, Lighthouse, build time)
- OSRM vs GraphHopper/Valhalla on the same Morocco extract
- InfluxDB vs TimescaleDB/Postgres at pilot volume
- Random Forest vs gradient boosting / calibrated probabilities on field data
- OR-Tools vs a small custom VRP heuristic for ≤5 stops
- Tailwind/custom components vs a component library (UI quality is a design choice)
- Polishing/memory tuning of the 707 MB backend image (jlink / layered jar / distroless)

## 5. Improvements found (and status)

- **Done this week:** removed dead unauthenticated STOMP/WebSocket stack; SSE
  tokens no longer travel in URLs; unused `puppeteer` devDependency removed;
  offline coordinate fallback in `LocationPicker`; one-command demo preflight.
- **P0 post-review fixes (29 Dec):** admin-only run-rule alerts (client no
  longer alerted before review); sealed-delivery reassignment blocked (+ test);
  `ARRIVED` location broadcasts accepted (matching UI/runbook); multi-stop guard
  skipping single-target scoring/breadcrumbs for concurrent active rounds
  (+2 tests); Compose data ports loopback-bound, `TZ=Africa/Casablanca`,
  demo profile env-overridable, InfluxDB ingestion off by default, backend
  healthcheck `GET /api/v1/health`; `.env.example` proof-key guidance; dossier
  over-claims and draft leftovers corrected. Backend suite: **279 tests**.
- **Next, post-exam (ranked):**
  1. Substitute a separate mandatory `PROOF_HMAC_KEY` + seal v3 (bind
     `code_verified`, `proof_distance_m`, drop-off/verification method),
     key versioning/KMS, remove legacy static handover code, mandatory off-host
     chain anchors; move Influx to gated/snapped/retained or replace it.
  2. GPS data-path correctness: device timestamps/accuracy + bounded validation,
     server-enforced source/field mode, durable trajectory summaries beyond the
     120-point Redis cap, test bursty/irregular cadence, multi-stop-aware
     targets, loop windowed features.
  3. Replace Spring AI `1.0.0-M4` milestone with a stable release or a small
     direct Ollama HTTP adapter; isolate the optional assistant.
  4. Benchmark InfluxDB vs TimescaleDB/Postgres at pilot volume; simplify the
     default stack if Timescale wins; move MQTT to an opt-in profile if unused.
  5. Slim the backend image (707 MB): layered jar/jlink/distroless; price as
     `BigDecimal`/`NUMERIC`.
  6. TypeScript/OpenAPI shared types + full-stack E2E in CI (real containers +
     tiny OSRM service); write-path/soak load tests; automated encrypted
     backups/restore drill; SAST/SCA/SBOM/Gitleaks/Dependabot.
  7. AI calibration + gradient-boosting comparison once field labels exist
     (shadow-mode pilot, separate STAGED anomalies, CNDP/Law 09-08/DPIA,
     worker notice/appeal/no-sanction).
  8. Move JWT from `localStorage` to HttpOnly cookies/BFF + tighter CSP;
     SSE revocation mid-stream; trusted-proxy XFF/global rate limits; OIDC
     `email_verified`.
  9. Scale-out: trajectory state, SSE emitters and login limiter in Redis.

## 6. Safe statement for the jury

> "We did not try to prove every tool optimal. We chose a conventional
> low-risk stack for a solo, local-first deployment, measured the critical
> paths — 23 µs model scoring, 1,175 req/s read load, 1,053 points/s time-series
> ingest, ~1.6 GiB idle — and we can name the alternatives and the conditions
> under which we would switch (Timescale over Influx, SSE over polling at high
> fan-out, TypeScript/OpenAPI, gradient boosting with field labels)."

# SwiftDeliver

**SwiftDeliver** is a last-mile delivery platform (Next.js frontend + Spring Boot backend, Postgres, Redis, OSRM) where clients book, pay and track parcels, couriers deliver with live GPS, and admins supervise — repository `github.com/OMAR-AmD/project_livraison_plateform`. We built it end to end: pricing runs off real OSRM roads and orders are auto-dispatched with OR-Tools VRP at payment capture; a Random Forest scores every GPS fix in-process (trained offline, validated on a noisy holdout with synthetic labels — decision-support, not field-proven), and one shared run rule (k=3 consecutive flags, or a single fix ≥ 0.97) drives both the live alert and the dashboard badge; deliveries are sealed with tamper-evident HMAC proofs chained seal-to-seal (each seal commits to its predecessor; deletions leave signed tombstones) and closed by GPS or a single-use 6-digit code, brute-force throttled (5/delivery, 20/courier per 15 min) on shared Redis counters that fail closed if the store is down; a local RAG assistant (Ollama, default 3B model for laptop compatibility, 8B optional) answers over the FAQ and live orders with cancel; and security (JWT/RBAC, rate limiting, logout revocation, no committed secrets — DB_PASSWORD and JWT_SECRET_KEY refuse to boot without real values), Docker, GitHub Actions CI (backend tests, frontend lint/build, auth E2E, container smoke tests — no cloud deploy step) and a self-hosted Docker Compose deployment are all in place, verified by 273 backend tests, Playwright suites, live chain and chat demos and a 15-check rehearsal.

### Update (Dec 2026) — production-hardening pass

Since the summary above: **279 backend tests** (0 failures) and a Playwright
frontend auth E2E job in CI (15 checks, network mocked: local login form,
PKCE `S256` challenge/state, callback exchange, tampered-state refusal). Local
stack hardening verified live: Mosquitto is TLS-only on 8883 with a generated
CA and per-courier MQTT identity (username = courier UUID; ACL `%u` lets a
courier write only under its own prefix); Keycloak RP-initiated logout works
end to end (`id_token_hint`, `post_logout_redirect_uri`, SSO session ended);
InfluxDB write probe **1,053.7 points/s** (p95 16.18 ms, 0 errors, 400 points
in 0.38 s); Actuator/Prometheus on management port 9090 (~53 KB scrape),
`X-Request-Id` correlation, alert rules + `health_alert.py`;
Flyway V1 baseline + V2 hot-path indexes with Hibernate `validate` tested on
both an existing and a fresh database; `DeliveryService` reduced from 17 to 11
dependencies by extracting `CourierTrackingService`.

Still open (honest): **0/150 real field runs** (pilot needed for #5), the full
concurrent `PATCH /location` + live-map polling / SSE notification load path is
not load-tested (Influx ingestion and read paths are), the backend is still a
single instance (in-memory trajectory state, in-memory SSE emitters, login
limiter), the Keycloak SPA has no silent refresh-token renewal, and migrations
have no down scripts (forward fix + backup). Details:
`docs/operations/{OBSERVABILITY,MIGRATIONS,LOAD_TEST,KEYCLOAK}.md` and
`docs/architecture/MQTT_TOPICS.md`.

Second hardening pass (Dec 28): the SSE stream now authenticates only through
the `Authorization` header (fetch stream in the sidebar; `?token=` rejected by
`JwtAuthenticationFilter`), the unused unauthenticated STOMP/WebSocket stack was
removed (live map = REST polling, notifications = SSE), and
`scripts/demo_preflight.ps1` verifies the whole local demo stack in one command.

Third pass — P0 from two external reviews (Dec 29): **279 backend tests**.
Admin-only run-rule alerts (no client "under review" before review); sealed
deliveries cannot be reassigned (unassign was already blocked); `ARRIVED`
accepts location broadcasts; multi-stop guard skips single-target scoring and
breadcrumbs for concurrent active rounds (panel shows UNAVAILABLE); Compose data
ports loopback-bound, `TZ=Africa/Casablanca`, demo profile env-overridable,
InfluxDB ingestion off by default, healthcheck `/api/v1/health`, PROOF_HMAC_KEY
guidance; dossier/docs over-claims and draft leftovers fixed. Remaining
review-gated work: seal v3 + separate proof key, device timestamps/source trust,
durable trails, Influx privacy, pilot redesign/legal (CNDP), full-stack CI,
cookies/CSP, backups/anchors, legacy code removal.

What's left follows the roadmap: **Nov (harden)** is closed - the handover throttle moved to shared Redis counters (atomic INCR+EXPIRE) with a lockout audit log and a PIT mutation pass (53/54 mutants killed), and seals are chained with `verifyChain` (locked head, tombstoned deletions, live 13/13 demo, proof-service PIT 92/92). In **Dec (prove on real data)**: rotating QR codes and a chain-head anchor (which closes the known tail-deletion gap), passive collection of 150 labelled runs, retraining v2 with a noisy re-evaluation, per-courier UEBA, and a load test + VPS decision. In **Jan (freeze)**: the final video and rehearsals. Known gaps: payment is simulated (no real PSP), the RAG chat is unavailable when Ollama is not running locally (the assistant degrades gracefully), demo accounts are public by design (`password123` locally; overridable with `DEMO_PASSWORD` in a deployment), and the stack targets self-hosted Docker Compose on a single host/VPS with local OSRM and rate-limited external tiles/geocoding only for map enrichment.

# Self-hosted deployment (Docker Compose)

SwiftDeliver is **local-first / self-hosted**. The project no longer ships a
vendor-specific cloud blueprint: deployment is a single Linux host (or VPS)
running the Docker Compose stack from this repository. Nothing in the code,
CI, or configuration depends on a particular PaaS.

## 1. Target host and prerequisites

| Item | Recommended | Notes |
|---|---|---|
| Host | Linux VPS / dedicated laptop | **4 GB RAM, 2 vCPU** recommended; measured idle stack ~1.6 GiB (OSRM is the largest consumer) |
| Docker | Engine + Compose plugin | `docker compose version` must work |
| Disk | 5–10 GB free | OSRM map data is ~1.7 GB and is not committed |
| Network | 80/443 public (optional) | Put an HTTPS reverse proxy in front; do not expose Postgres, Redis, backend management port or MQTT directly |

Prepare the map once (takes 20–60 min; see `scripts/prepare-osrm.sh`):

```bash
./scripts/prepare-osrm.sh              # Morocco, writes osrm-data/
```

## 2. Configure environment

```bash
cp .env.example .env
# Edit .env:
#   JWT_SECRET_KEY=<at least 32 random bytes, e.g. openssl rand -hex 32>
#   DB_PASSWORD=<strong password>
# Optional:
#   DEMO_PASSWORD=<password for the seeded demo accounts>
#   OLLAMA_BASE_URL=... (only if the optional assistant is used)
```

The backend refuses to boot without `JWT_SECRET_KEY` and `DB_PASSWORD`; there
are no committed default secrets. Compose reads `.env` automatically.

For MQTT/TLS (optional): generate the local CA/server certificate, e.g. on
Windows `powershell -ExecutionPolicy Bypass -File scripts/gen_mqtt_certs.ps1`
(or run `scripts/gen_mqtt_certs.ps1` with `pwsh` on Linux); certificates go to
the gitignored `infra/mosquitto/certs/`. Before using the MQTT simulator,
provision courier identities with `python scripts/provision_mqtt_courier.py --all`.

## 3. Start and verify the stack

```bash
docker compose up -d --build
```

Seven services start by default: `postgres`, `redis`, `osrm`, `influxdb`,
`mosquitto`, `backend`, `frontend`. On boot the backend runs Flyway migrations
(V1 baseline + V2 indexes, see `MIGRATIONS.md`) and Hibernate schema
validation; the `demo` profile seeds the demo accounts and orders if the
database is empty.

Verify from the host:

```bash
curl -fsS http://localhost:3000/login >/dev/null && echo "frontend OK"
curl -fsS http://localhost:8080/api/v1/health
# -> {"status":"UP","fraudModel":"loaded","fraudTrees":120}
curl -fsS http://localhost:9090/actuator/health
curl -fsS "http://localhost:5000/route/v1/driving/-7.6311,33.5891;-7.5898,33.5731?overview=false"
# -> {"code":"Ok",...}
docker logs delivery_backend 2>&1 | grep -E "Flyway|Successfully applied|Started BackendApplication"
```

On Windows, `powershell -ExecutionPolicy Bypass -File scripts/demo_preflight.ps1`
runs the same checks plus demo logins, Mosquitto TLS reachability, Prometheus
and the SSE `?token=` rejection check.

**Management port:** `127.0.0.1:9090` is published on host loopback only for
Prometheus scraping and local checks. Never expose it publicly. Postgres
(`5432`), Redis (`6379`), OSRM (`5000`), InfluxDB (`8086`) and Mosquitto
(`8883`) should be reachable only on loopback or the private Docker network in
a VPS deployment; adjust/remove host port mappings in a production override file
if needed.

## 4. Optional HTTPS reverse proxy

Terminate TLS with Caddy/Nginx/Traefik and proxy `/` to the frontend container
(`http://127.0.0.1:3000`). The frontend's Next.js rewrites already proxy `/api/*`
to the backend and `/osrm/*` to OSRM, so browsers use one origin. Set
`CORS_ALLOWED_ORIGINS=https://your-domain.example` only if direct cross-origin
API clients need it. Spring uses `forward-headers-strategy: framework`, so
`X-Forwarded-Proto: https` from the proxy makes HSTS and redirects correct.

## 5. Upgrades, data and backups

- **Upgrade:** `git pull && docker compose up -d --build`. Flyway applies new
  migrations before Hibernate starts; if a migration fails the backend exits and
  the old containers stay untouched.
- **Rollback:** there are no down migrations; keep a pre-upgrade dump and restore
  it, then fix forward with a new migration.
- **PostgreSQL backup (example):**
  ```bash
  docker exec delivery_postgres pg_dump -U admin -d delivery_db > backup.sql
  ```
- **Volumes:** Postgres/Redis data lives in Docker volumes; map data lives in
  `osrm-data/`; InfluxDB has its own volume. Back up what you need before
  replacing a host.
- **Demo vs real use:** `SPRING_PROFILES_ACTIVE=demo` (the compose default)
  creates public demo accounts (`password123` or `DEMO_PASSWORD`). For a real
  deployment, change the demo password or remove the demo profile and create
  the admin out of band (registration never grants `ADMIN`).

## 6. CI/CD boundary

GitHub Actions (`.github/workflows/ci.yml`) runs four jobs: **Backend** (tests on
a fresh Postgres + pgvector service, Flyway V1→V2, 273 tests), **Frontend**
(lint + build), **Frontend auth E2E** (Playwright, 15 checks), and **Container
images** (builds both images and smoke-tests the compose stack). CI has **no
deployment step and no cloud-vendor dependency**: deployment is the explicit
`docker compose up -d --build` on your host.

## 7. Honest limits

- Single backend instance: in-memory trajectory state, SSE emitters and login
  limiter block naive horizontal scaling (`OBSERVABILITY.md`).
- No built-in orchestrator/autoscaler, managed backups or zero-downtime deploy;
  that is deliberate for a single-host academic/pilot deployment.
- Public map tiles and address search call external OSM/Nominatim services;
  the exam/offline fallback is in `docs/jury/OFFLINE_DEMO.md`.

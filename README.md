# SwiftDeliver - Delivery Management Platform

SwiftDeliver is a modern, full-stack web application designed to manage package deliveries. It connects Clients, Couriers (Livreurs), and Administrators through a unified, role-based platform. 

The system uses two quite different kinds of automation. **Google OR-Tools**
solves the multi-stop courier routing problem; a **Random Forest, trained
offline and evaluated in-process**, scores every courier GPS broadcast for
trajectory anomalies — a review aid, not a fraud verdict. **OSRM** supplies the
real road network. Live positions are refreshed by short REST polling against a
30-second Redis cache, notifications are pushed over SSE (consumed with
`fetch()` so the JWT stays in the `Authorization` header), and courier fixes can
also arrive over **MQTT/TLS**.

---

## 🗺️ Project map

| Section | Open | What it contains |
| :--- | :--- | :--- |
| **AI / ML** | [`ml/README.md`](ml/README.md) · [`docs/ai/`](docs/ai/) | Offline training and evaluation (`ml/train_fraud_model.py`, reports), model v2 notes (`ml/MODEL_V2.md`), AI audit docs |
| **Backend** | [`backend/README.md`](backend/README.md) | Spring Boot app: `modules/{auth,delivery,ai,field,notification}`, model artifact, tests |
| **Frontend** | [`frontend/README.md`](frontend/README.md) | Next.js app: `src/app`, `src/components`, `src/lib`, verification scripts |
| **Documentation** | [`docs/README.md`](docs/README.md) | Architecture, operations, project history, security, presentation and reference PDFs |
| **Scripts** | [`scripts/README.md`](scripts/README.md) | OSRM preparation, render blueprint checks, RAG regression, demo helpers |
| **Stack config** | [`docker-compose.yml`](docker-compose.yml) · [`render.yaml`](render.yaml) · [`init.sql`](init.sql) | Local stack, cloud blueprint, pgvector bootstrap |
| **Archive** | `archive/` | Old DB snapshots, scratch helper scripts, course material (gitignored) |

---

## 🔑 Demo accounts

A ready-made dataset is available so the platform can be explored without
registering anything. **It only exists after you run the seeder**, which is
opt-in and never touches a database that already has users in it:

```bash
cd backend
mvnw.cmd spring-boot:run -Dspring-boot.run.profiles=demo
```

Then open **http://localhost:3000** and sign in with any of these. The password
is `password123` for all of them.

| Email | Role | What it lets you check |
| :--- | :--- | :--- |
| `admin@swift.com` | `ADMIN` | Dashboard KPIs, fleet map, manual courier assignment |
| `courier1@swift.com` | `LIVREUR` | 3 stops, one already in transit — route optimisation and status changes |
| `courier2@swift.com` | `LIVREUR` | 2 assigned stops |
| `client1@swift.com` | `CLIENT` | Has an in-transit order, so the live tracking map works |
| `client2@swift.com` | `CLIENT` | 2 assigned orders |
| `client3@swift.com` | `CLIENT` | 2 **unpaid** orders — the quote → pay → dispatch path |

The seeded data spans every delivery state (`PENDING`, `ASSIGNED`,
`IN_TRANSIT`, `DELIVERED`, `CANCELLED`) and both payment axes, so the
dashboards and the activity feed have something real to show. All KPIs are live
aggregates from the database — an empty database reports zero rather than an
invented number.

**Worth trying:** sign in as `client3@swift.com`, create a delivery and watch
the fare be computed from the real road route, then pay for it. A courier is
only assigned *after* payment is captured, so an unpaid order never occupies a
courier's capacity.

> The seeder is the only way to obtain an administrator. Registration refuses
> the `ADMIN` role on purpose, because the role is chosen by the caller and
> accepting it would let anyone take over the platform.

---

## 🚀 Features by Role

### 👤 Client
- Request new deliveries via an interactive map (Address Auto-completion).
- **Simulated Payment Gateway** (Stripe-like secure checkout experience).
- Real-time GPS tracking drawn inline on the deliveries page for your active order — live, scoped to your own delivery, and sized as a section so the order list stays in view.
- Rate the courier and leave reviews upon delivery completion.

### 🚚 Courier (Livreur)
- View a dedicated dashboard of assigned deliveries.
- **AI Route Optimization**: Automatically computes the mathematically optimal path to visit all pickup and drop-off points using Google OR-Tools.
- **Simulate Movement**: Replays GPS positions along the optimized route, fetched live from the routing engine, for demonstration purposes.

### 🛡️ Admin
- Live dashboard with platform analytics. Every figure is a live aggregate computed by the database; nothing is seeded or backfilled, so an empty database honestly reports zero.
- Manage user roles and system settings.
- Real-time event feed of what is happening on the platform.
- **AI movement-integrity monitor**: every courier position update is scored in-process by a Random Forest over movement features. A flagged delivery shows its score curve in the modal, and the panel states that the training data is synthetic rather than presenting the model as field-proven. The model detects trajectory **anomalies**; "fraud" is only the conclusion an admin may reach after review — see `docs/GLOSSARY.md`.
- **Verifiable proof of delivery**: confirming a delivery requires a fresh GPS fix within 500 m of the drop-off, and the event is sealed with an HMAC-SHA256 that only the server can produce. An admin can re-derive the seal later to check it still holds.

---

## 🏗️ Tech Stack

### Backend
- **Java 17** & **Spring Boot 3.4.1**
- **Google OR-Tools** (Vehicle Routing Problem AI)
- **Spring Security + JWT** (stateless authentication, `tokenVersion` revocation); optional **Keycloak/OIDC** resource-server mode with browser PKCE + RP-initiated logout (`OIDC_ENABLED=true`)
- **PostgreSQL 15 + pgvector** with **Flyway** versioned migrations; Hibernate runs in `validate` mode
- **Redis 7** — live positions (30 s TTL), movement-score trails, handover throttles, dispatch state
- **MQTT/TLS (Mosquitto 2)** — optional courier GPS ingestion on `ssl://…:8883` with per-courier identities and ACLs
- **InfluxDB 2** — optional GPS time series (`GET /admin/deliveries/{id}/gps-history`)
- **Spring Boot Actuator + Micrometer Prometheus** — metrics on a separate management port (`9090`), `X-Request-Id` correlation
- **Spring AI + Ollama** (optional local assistant) and **SSE** notifications; live map positions use short REST polling (no WebSocket broker)
- **JUnit 5 + Mockito** — 273 backend tests

### Frontend
- **Next.js 14** (React 18, App Router)
- **Tailwind CSS** with a custom dark design system (see *Design system* below)
- **Leaflet & React-Leaflet** (interactive maps)
- **OpenStreetMap raster tiles**, darkened at the CSS layer so no keyed tile service is required

---

## 🎨 Design system

The interface is built from three ideas, defined once in `tailwind.config.js` and
consumed through semantic class names in `src/app/globals.css`:

- **One neutral ramp (`ink`)** carries the whole dark theme. Every surface is a
  deliberate step on that ramp rather than a default Tailwind colour.
- **One accent (`signal`)** — a hi-visibility orange reserved for the primary
  action *and* for the live/in-transit state, so colour always carries meaning.
- **Semantic aliases** (`surface`, `line`, `content`) mean components never
  reference a raw ramp step, so the theme can be retuned in one file.

Component classes: `surface`, `surface-raised`, `surface-interactive`, `btn-primary`
/ `-secondary` / `-ghost` / `-danger`, `label`, `input`, `status-*`, `badge-*`,
`stat-value`, `table-head`, `page-title`.

Fonts are **self-hosted** from `src/app/fonts` via `next/font/local`. There is no
`@import` of a remote font service at runtime.

### Dark map tiles without a paid basemap

The only basemap that needs no API key is the standard OpenStreetMap raster, which
is light. Rather than introduce a keyed (and metered) tile provider, the tile pane
is inverted and hue-rotated via CSS in `globals.css`, leaving markers and polylines
untouched so the accent colour stays accurate.

OpenStreetMap's tile server is a free public service whose usage policy
discourages exactly this kind of application use, so it throttles under load and
can return nothing at all. When that happens the map no longer fails silently:
every map shares one `BasemapLayer` component that

- substitutes a local fallback tile, so a broken basemap looks broken rather than
  like an empty grey rectangle with markers floating on it,
- shows a notice explaining that positions and routes are still accurate, with a
  working **Retry** button, and
- retries on a backoff so a throttled server is not hammered.

Point `NEXT_PUBLIC_TILE_URL` at your own tile server to remove the dependency
entirely — for example `/tiles/{z}/{x}/{y}.png` proxied to a container serving
tiles generated from the same OpenStreetMap extract that `scripts/prepare-osrm.sh`
already downloads. The template accepts the standard `{z}/{x}/{y}` placeholders,
so no code change is needed.

`frontend/verify_basemap.js` asserts this behaviour by blocking every tile request
and checking that the user is told and that Retry works. It exits non-zero if the
warning ever stops appearing, so the regression cannot come back quietly.


---

## ⚙️ How to Run Locally

> **One command, whole stack.** `docker-compose.yml` builds and runs all seven
> services (Postgres, Redis, OSRM, InfluxDB, Mosquitto, backend, frontend);
> Keycloak is an optional `keycloak` profile. Copy the environment file, put
> real secrets in it, and start it:
>
> ```bash
> cp .env.example .env          # then set JWT_SECRET_KEY (openssl rand -hex 32) AND DB_PASSWORD
> docker compose up -d --build
> ```
>
> Then open `http://localhost:3000`. Before a demo, run the preflight:
>
> ```powershell
> powershell -ExecutionPolicy Bypass -File scripts/demo_preflight.ps1
> ```
>
> It checks Docker, `.env`, TLS material, the seven services, backend health and
> the loaded model (120 trees), OSRM, InfluxDB, Mosquitto TLS, the frontend
> proxy, the three demo logins, and that the SSE stream rejects `?token=` URLs.
>
> Two things the one-liner does not hide: routing still needs prepared map data
> for offline use (step 1 below); without it, quotes and bookings fall back to
> the public OSRM demo server — slower and rate-limited, and the log says which
> engine priced each order. And the container reaches Ollama on the host through
> `host.docker.internal`. The numbered steps below are the local-development path
> (Maven + npm), which needs no map data to boot.

### Prerequisites

| Requirement | Version | Notes |
| :--- | :--- | :--- |
| Docker + Docker Compose | any recent | Brings up PostgreSQL, Redis, OSRM |
| Java | 17 | Backend toolchain |
| Maven | 3.8+ | Or use the bundled `./mvnw` |
| Node.js | 18+ | Frontend |
| **Ollama** | any recent | **Only for the AI assistant — see below** |

### About Ollama (optional)

The customer assistant runs entirely on your machine: a local language model
served by [Ollama](https://ollama.com), with the FAQ embedded into pgvector by
a local embedding model.

**Ollama is optional.** If it is not running, the platform still starts and every
other feature works — booking, server-side pricing, payment capture, auto-dispatch,
live tracking and the admin dashboard. Only the chat widget reports itself
unavailable, and the startup log prints the commands needed to enable it.

To enable the assistant:

```bash
ollama serve                      # in its own terminal
ollama pull llama3.2:3b           # chat model (~2 GB, runs on a plain laptop CPU)
ollama pull nomic-embed-text      # embedding model for pgvector
```

The two model names are configured in `backend/src/main/resources/application.yml`
and can be overridden with `SPRING_AI_OLLAMA_CHAT_MODEL` and
`SPRING_AI_OLLAMA_EMBEDDING_MODEL`. The default chat model is `llama3.2:3b`, a
deliberate middle: the 1B model proved too small in testing (it ignored the FAQ
and fired the cancellation tool on unrelated questions), while 8B answers best
but costs a ~5 GB download and is slow without a GPU. For maximum answer
quality set `SPRING_AI_OLLAMA_CHAT_MODEL=llama3.1:8b` and pull that one instead.
The FAQ corpus is rebuilt into the vector store on every startup, so editing
`faq.txt` takes effect on the next boot.

### Seed demo data (optional)

To populate the platform with realistic accounts and orders in every state:

```bash
cd backend
mvnw.cmd spring-boot:run -Dspring-boot.run.profiles=demo
```

The seeder is bound to the `demo` profile, so it can never run against a real
database by accident. It creates an administrator, couriers, clients, and
deliveries spanning pending / assigned / in-transit / delivered / cancelled.

**Default accounts created by the seeder** are listed in
[Demo accounts](#-demo-accounts) above.

> Administrator accounts cannot be created through `/register` — the role is
> client-controlled, so accepting it would let anyone take over the platform. The
> seeder grants it directly, or you can promote an account with SQL:
> ```sql
> UPDATE users SET role = 'ADMIN' WHERE email = 'you@example.com';
> ```

---

### 1. Prepare Map Routing Data (OSRM)
The routing data is ~1.7 GB, so it is not committed to Git. You have to download
and compile it once, before starting the containers.

Run the preparation script (Git Bash, Linux or macOS):

```bash
./scripts/prepare-osrm.sh              # Morocco
./scripts/prepare-osrm.sh portugal     # any other Geofabrik region
```

It downloads the extract, runs `osrm-extract` → `osrm-partition` →
`osrm-customize` in Docker, and leaves the result in `osrm-data/`. Expect
20–60 minutes depending on your hardware, and several GB of disk. Nothing is
installed on your machine. It is idempotent: re-running it does nothing unless
you pass `--force`.

> **The three compile steps are all required.** `docker-compose.yml` starts the
> engine with `osrm-routed --algorithm mld /data/map.osrm`, so the data must be
> preprocessed for the multi-level Dijkstra algorithm. If you only run
> `osrm-extract`, the container will start but serve no routes.

Verify the engine before going further — a distance of `0` means OSRM is
answering but has no road network loaded:

```bash
curl 'http://localhost:5000/route/v1/driving/-7.5898,33.5731;-7.6311,33.5891?overview=false'
# -> {"code":"Ok", ... "distance": 5623.2, ...}
```

### 2. Start the Stack
Recommended path — everything in Docker (Postgres, Redis, OSRM, InfluxDB,
Mosquitto, backend, frontend):

```bash
docker compose up -d --build
powershell -ExecutionPolicy Bypass -File scripts/demo_preflight.ps1
```

The backend runs Flyway migrations (V1 baseline + V2 indexes) and Hibernate
schema validation at boot. The preflight script prints
`DEMO PREFLIGHT: ALL CHECKS PASSED` when the stack is ready.

For a local Maven/npm development run instead, start just the infrastructure
(`docker compose up -d postgres redis osrm influxdb mosquitto`), then follow
steps 3 and 4. Mosquitto requires the local TLS material from
`scripts/gen_mqtt_certs.ps1` (generated automatically by the preflight).

### 3. Start the Backend (local development)
The backend requires a JWT signing key. There is deliberately no default value
committed to the repository, so generate one (any 32+ random bytes will do):

```bash
# macOS / Linux
export JWT_SECRET_KEY=$(openssl rand -hex 32)

# Windows PowerShell
$env:JWT_SECRET_KEY = -join ((1..64) | ForEach-Object { '{0:x}' -f (Get-Random -Max 16) })
```

Then start the application:
```bash
cd backend
mvn clean install
mvn spring-boot:run          # add -Dspring-boot.run.profiles=demo for sample data
```
*(The backend will start on `http://localhost:8080`)*

The same variable is required to run the tests: `mvn test`.

```powershell
cd backend
.\mvnw.cmd test                 # 273 tests; needs local Postgres + Redis (docker compose up -d postgres redis)
```

The backend test suite runs Flyway (V1 baseline + V2 indexes on a fresh database,
version-1 baseline + V2 on an existing one) and Hibernate in `validate` mode —
see [`docs/operations/MIGRATIONS.md`](docs/operations/MIGRATIONS.md).

**Frontend auth E2E** (Playwright, network mocked, no backend required):

```powershell
cd frontend
npm run build
npm run start                   # serves http://localhost:3000
# another terminal, from frontend/
node e2e/auth_smoke.js          # 15 checks: local form, PKCE S256, callback, bad state
```

The same script runs in the `frontend-e2e` CI job.

### 4. Start the Frontend (local development)
In a new terminal, navigate to the `frontend` directory, install dependencies, and run the development server:
```bash
cd frontend
npm install
npm run dev
```
*(The frontend will start on `http://localhost:3000`)*

#### How the frontend reaches the backend

The browser never calls the backend or the routing engine directly. Both are
proxied through the Next.js origin by the rewrites in `frontend/next.config.mjs`:

| Browser requests | Proxied to | Configured by |
| --- | --- | --- |
| `/api/*` | `http://localhost:8080` | `BACKEND_URL` |
| `/osrm/*` | `http://localhost:5000` | `OSRM_URL` |

This keeps the client free of hard-coded hosts and ports, and means OSRM never has
to be exposed publicly with permissive CORS.

---

## 💳 Pricing and payment

The **server** is the single source of truth for price. A delivery is quoted from
the real OSRM road route (not a straight-line estimate), and the figure returned
to the browser is the figure that gets stored:

1. `POST /api/v1/client/deliveries/quote` — prices a delivery, returns
   `distanceKm`, `durationSeconds`, `price`, `exceedsTimeLimit`.
2. `POST /api/v1/client/deliveries` — creates the order as `PENDING_PAYMENT`,
   re-computing the price server-side. The 45-minute limit is enforced here.
3. `PATCH /api/v1/client/deliveries/{id}/pay` — captures payment, sets `PAID`, and
   **only then** hands the order to the auto-dispatcher.

`paymentStatus` therefore distinguishes `PENDING_PAYMENT`, `PAID`, `VOIDED` and
`REFUNDED`. Revenue is the sum of `PAID` orders only, so an unpaid or failed
checkout cannot be counted as revenue.


---

## 🔐 Authentication & Roles

Self-service registration can create a `CLIENT` or a `LIVREUR` account only. The `ADMIN` role is **never** accepted from the `/register` endpoint — the role is client-controlled, so allowing it would let anyone POST `{"role":"ADMIN"}` and authenticate as an administrator. Promotion to `ADMIN` is intentionally an out-of-band operation.

**To reach the Courier or Admin dashboards:**

The quickest route is the demo seeder described above, which creates an
administrator, two couriers and three clients in one command:

```bash
cd backend
mvnw.cmd spring-boot:run -Dspring-boot.run.profiles=demo
```

| Email | Password | Role |
| :--- | :--- | :--- |
| `admin@swift.com` | `password123` | `ADMIN` |
| `courier1@swift.com` | `password123` | `LIVREUR` |
| `client1@swift.com` | `password123` | `CLIENT` |

These are public demo accounts with published passwords, seeded only under the
`demo` profile (including the public cloud instance) so the platform is
demoable on first boot. They hold demo data only; nothing about them is a
production credential. Locally the password is the documented `password123`;
on Render it is a generated `DEMO_PASSWORD` (dashboard → backend service →
Environment), and every boot re-syncs the accounts to whatever value is set,
so the dashboard value always works. Connection secrets (`JWT_SECRET_KEY`,
`DB_PASSWORD`) are different: they have no defaults anywhere and refuse to boot without real values.

If you would rather promote an account you registered yourself, do it directly
in the database. Registration refuses the `ADMIN` role on purpose, because the
role is chosen by the caller and accepting it would let anyone take over the
platform:

```bash
docker exec -it delivery_postgres psql -U admin -d delivery_db
```

```sql
UPDATE users SET role = 'ADMIN'   WHERE email = 'you@example.com';
UPDATE users SET role = 'LIVREUR' WHERE email = 'you@example.com';
```

Log out and back in afterwards, because the role is baked into the JWT at login.

### Session security

Tokens are stateless but not irrevocable. Signing out (`POST /api/v1/auth/logout`)
bumps a per-account `tokenVersion` on the user; `JwtService` embeds it as the `tv`
claim and refuses any token whose claim no longer matches. A token captured before
sign-out is therefore dead afterwards, on every device, not merely forgotten by the
browser that signed out. A token minted before this feature has no `tv` claim and
is read as version 0 rather than signing every account out on upgrade.

Failed sign-ins are rate-limited in memory (5 per account, 50 per client address,
in a 15-minute window). The account counter is the primary control because it
cannot be spoofed with an `X-Forwarded-For` header, and a successful sign-in
clears it. The window resets on restart and is per-instance — a deliberate
trade-off for the single-instance free tier, documented rather than hidden.

---

## 📚 Documentation

| Document | What it covers |
| :--- | :--- |
| [`docs/README.md`](docs/README.md) | Index of every document, grouped by section (AI, architecture, operations, project, security, presentation) |
| [`docs/architecture/PROJECT_OVERVIEW.md`](docs/architecture/PROJECT_OVERVIEW.md) | The whole platform in one self-contained document |
| [`docs/operations/API_REFERENCE.md`](docs/operations/API_REFERENCE.md) | Every endpoint, with request/response shapes and the role required |
| [`docs/architecture/SYSTEM_ARCHITECTURE.md`](docs/architecture/SYSTEM_ARCHITECTURE.md) | Module map, the delivery/payment/dispatch flow, data model, and the AI subsystem |
| [`docs/operations/DEPLOY.md`](docs/operations/DEPLOY.md) | Deploying the whole stack to a public cloud on a free tier, and verifying that what came up is what was described |
| [`docs/operations/DEMO.md`](docs/operations/DEMO.md) | The ten-minute demo runbook |
| [`docs/ai/AI_AUDIT_ONE_PAGER.md`](docs/ai/AI_AUDIT_ONE_PAGER.md) · [`AI_AUDIT_RUNBOOK.md`](docs/ai/AI_AUDIT_RUNBOOK.md) | AI defence sheet and audit Q&A |
| [`ml/MODEL_V2.md`](ml/MODEL_V2.md) · [`docs/GLOSSARY.md`](docs/GLOSSARY.md) | Current model protocol/numbers and the anomaly-vs-fraud naming glossary |
| [`scripts/argumentaire_securite_realiste.tex`](scripts/argumentaire_securite_realiste.tex) | The written defence: the rubric baseline, the AI innovation, and an explicit account of what is planned or a known limit, each claim tied to a command that reproduces it |
| [`scripts/justification_securite.tex`](scripts/justification_securite.tex) | Why the security/Data/AI axis was chosen (written before development); each axis is labelled with what was actually delivered and points back to the argumentaire |
| [`docs/operations/FIELD_COLLECTION.md`](docs/operations/FIELD_COLLECTION.md) | Activating the opt-in #5a field collection: consent, labeling, retention and the honest 0/150 counter |
| [`render.yaml`](render.yaml) | The cloud blueprint: both app images, Postgres, and the Redis-compatible cache |
| [`scripts/prepare-osrm.sh`](scripts/prepare-osrm.sh) | One-command routing data preparation |

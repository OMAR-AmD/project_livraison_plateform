# SwiftDeliver — demo runbook

> **Current model v2 (2026-12-13):** 120 trees, threshold **0.775**, trained on
> OSRM roads with a leak-free run-level split. The numbers in this runbook are
> the v2 figures; the full report is `ml/MODEL_V2.md` (v1 audits are historical).

A solo demo that fits in about ten minutes. Every duration below was measured on
the local stack during a full rehearsal, not estimated. The ordering is the one
validated end-to-end by `frontend/rehearse_demo.js` (see "Full rehearsal" below).

Accounts — public demo accounts with a published password (`password123` locally;
a self-hosted deployment may override it with `DEMO_PASSWORD`):
`admin@swift.com`, `courier1@swift.com`,
`courier2@swift.com`, `client1@swift.com`, `client2@swift.com`,
`client3@swift.com`. They exist so the local demo stack is demoable
on first boot and hold demo data only.

---

## 0. Before the demo (about 5 minutes, not shown)

| Check | Command / action | Expected |
| :--- | :--- | :--- |
| Preflight | `powershell -ExecutionPolicy Bypass -File scripts/demo_preflight.ps1` | ends with `DEMO PREFLIGHT: ALL CHECKS PASSED` |
| Stack up | `docker compose up -d` | 7 services; `docker ps` all healthy |
| Backend AI loaded | `curl http://localhost:8080/api/v1/health` | `"fraudModel":"loaded","fraudTrees":120` |
| OSRM up | `curl "http://localhost:5000/route/v1/driving/-7.6311,33.5891;-7.5898,33.5731?overview=false"` | `"code":"Ok"` |
| Frontend | open `http://localhost:3000/login` | login page |
| **Warm the assistant** | send one question in the client chat | first answer 20–40 s (loads the model); it is then warm for ~5 min |
| Offline fallback | see [`../jury/OFFLINE_DEMO.md`](../jury/OFFLINE_DEMO.md) | standard coordinates ready; backup video tested offline |
| Optional services | InfluxDB ingestion is **off by default** (`INFLUX_ENABLED=false` in compose); set `INFLUX_ENABLED=true` only if you want the admin GPS-history demo. Postgres/Redis/OSRM/Influx ports are loopback-bound. | Core demo does not need Influx ingestion. |

The assistant is a **local-only** feature (Ollama lives on the host). No cloud
host is required: the core demo runs entirely on the local Docker stack; only
public map tiles and address search call the internet (coordinate fallback in
the offline runbook).

Optional but recommended: run the whole sequence once as a rehearsal. It plays
the real UI and the real scripts in order and timestamps every phase:

```bash
cd frontend
node rehearse_demo.js
```

---

## 1. CI/CD + local stack (~2 min, no login)

1. GitHub → **Actions**: show the latest run green — jobs *Backend*,
   *Frontend*, *Frontend auth E2E*, *Container images*.
2. Open the local frontend: `http://localhost:3000/login`.
3. Backend health (through the app's real path):
   `http://localhost:3000/api/v1/health` →
   `"fraudModel":"loaded","fraudTrees":120`.

Talking point: the same commit is what CI tested and what Docker Compose runs
on this machine. CI has no deploy step and no cloud-vendor dependency;
deployment is the explicit self-hosted `docker compose up -d --build` (see
`DEPLOY.md`).

---

## 2. Security (~1 min) — run this FIRST

Security comes before any dashboard is opened, deliberately:
`verify_auth_hardening.js` signs out `admin@swift.com`, which revokes any admin
browser session. If it ran last, the admin tab would be dead for the rest of the
demo. Run first, it is invisible.

```bash
cd frontend
node verify_auth_hardening.js   # measured 1.1 s, 11/11
node verify_proof.js            # measured 1.5 s, 23/23
```

* sign-out bumps `tokenVersion`; the **same** token is then refused (403), a
  fresh sign-in works;
* the 6th wrong password in 15 min → **429** with `Retry-After: 900`;
* a delivery proof is an HMAC over the sealed fields and re-verifies via
  `GET /api/v1/admin/deliveries/{id}/proof`.

It uses a throwaway account for the rate-limit test, so no demo account is ever
locked.

---

## 3. Baseline booking (~1.5 min) — `client1@swift.com`

1. **My deliveries** → **New delivery**.
2. Description e.g. `Demo parcel`; set pickup and drop-off by **clicking the
   map**. Click the map, wait for the address box to fill, repeat for the second
   point. On a phone you can press **📍 Use my GPS location** instead: it drops
   the pin and fills the box with the reverse-geocoded address. Once the pickup
   is set it stays visible on the **drop-off** map as a blue **Pickup** pin, so
   you can place the second point relative to it (the map frames both pins).
3. **Continue to payment** — the price comes from the server (measured 0.3–0.4 s;
   ~29–32 MAD for two Casablanca points).
4. Confirm payment. Measured **4.6 s** to create + capture; the order flips to
   `ASSIGNED` and a courier appears on it (the dispatcher balances the fleet, so
   it may be courier2 with courier1 already loaded).

**Do not type "Centre, Casablanca".** Nominatim resolves it to the Centre region
of **Cameroon**; the road route then exceeds the 45-minute limit and checkout
refuses to open. If you prefer to type, use full unambiguous queries
(`Anfa, Casablanca, Morocco`) and check the pin lands inside the city.

Talking point: the order is unpaid until capture; dispatch runs only after
payment, so a failed checkout never occupies a courier.

> **No internet / Nominatim down?** Paste coordinates directly instead of
> typing an address: pickup `33.58910, -7.63110`, drop-off `33.57310, -7.58980`
> (measured OSRM route ≈ 5.7 km). `LocationPicker` accepts `lat, lng` without
> calling Nominatim and falls back to the coordinate label on map clicks too.
> Full fallback plan, hotspot checklist and backup-video script:
> [`../jury/OFFLINE_DEMO.md`](../jury/OFFLINE_DEMO.md).

---

## 4. Live tracking (~1.5 min) — two windows

1. **client1** — the inline live section is already on **My deliveries**; it
   reads `Connecting…` and is section-sized (measured **340 px**, section
   **436 px**), not a full-page map.
2. **courier1** (second window / incognito) — **Assigned round** → the new stop
   → **Start delivery**. The status becomes `IN_TRANSIT`, the courier badge says
   *Simulating GPS*, and the courier starts broadcasting along the OSRM route
   (optimiser **2.1 s**, OSRM proxy **0.04 s**).
3. Back on **client1** — the section turns `Live · <time>` with the courier
   marker. Measured **4.7 s** from *Start delivery* to `Live` in the rehearsal.

Note: the simulation reaches the destination and auto-marks the order
`DELIVERED`. A long route at the 1 s cadence takes ~72 s off-peak and ~215 s in
rush hour (07–09, 17–19). For repeated demos, book a **fresh** order each time so
client1 always has an active one.

### Handover code — confirming at the door (~1 min)

Where GPS cannot place the courier within 500 m (courtyard, medina alley,
dead battery zone), the recipient shows a code instead:

1. **courier1** — on the stop, **Mark arrived**. The order turns `ARRIVED`:
   the client section reads "your courier has arrived", the position keeps
   broadcasting, and the simulator will never auto-seal it — arrival waits
   for the human or the code. Skipping straight from `ASSIGNED` to
   `DELIVERED` is refused (HTTP 400); the admin override stays unrestricted.
2. **client1** — on the active order, **Code**: a QR plus six big digits.
   The code is HMAC-derived per order, issued only to the owning client, and
   single-use (refused once the order closes).
3. **courier1** — **Scan code**: point the camera at the QR
   (`BarcodeDetector`, no dependency) or type the six digits — the fallback
   that also makes the desktop demo work.
4. A wrong code is refused with `Invalid handover code` and changes nothing.
   Repeated wrong codes are **throttled** (HTTP 429 + `Retry-After`): 5 misses
   per delivery, 20 per courier, per 15-minute window — so a six-digit code is
   not brute-forceable. The right code seals the delivery with `codeVerified`,
   even with no usable position (sealed coordinates fall back to the
   destination, with no distance claim — the proof never invents a GPS fix).

Talking point: the code proves code-presence, GPS proves place — the sealed
proof records which factors it had. A forwarded photo of the code would defeat
it, which is stated on screen rather than hidden. Verify with
`node verify_handover.js` (12 checks).

### Optional: the courier's real phone GPS

The mode is picked automatically: the laptop and the rehearsal stay on the
simulator, so their behaviour is deterministic. To show a **real** trajectory:

1. Open the app in a **secure context** on the phone (HTTPS through a TLS
   reverse proxy, or `localhost`), sign in as **courier1**, start the delivery.
2. The badge reads **Sharing live location** (not *Simulating GPS*), and the
   client section follows the phone as you move. Zoom to street level (up to
   zoom 19) to see the marker track small movements.
3. Switch either way at any time with the header button **Use my real GPS** /
   **Simulate route**.
4. While sharing, the page holds a **screen wake lock** so the phone does not
   sleep: a sleeping phone suspends geolocation, which used to make the client
   read **Signal lost** mid-delivery. Locking the screen by hand still does.

Geolocation is only allowed in a **secure context**, so `localhost` on the
laptop works, and a phone needs HTTPS; the plain LAN URL
`http://192.168.137.1:3000` cannot use it — there the button warns and stays on
the simulator. For the exam, the simulator is deterministic and recommended.
Verify end-to-end with `node verify_real_gps.js` (localhost) or keep the
simulator for the stage.

---

## 5. AI movement integrity (~1.5 min) — the graded innovation

> **Current audit setup:** `DEMO-CLIENT1-NORMAL` and `DEMO-CLIENT2-FRAUD` are
> prepared with normal baseline points. Run
> `node scripts/setup_demo_orders.js --drive` in front of the professor to make
> the alert appear; refresh the fleet table during the run. The
> `verify_fraud_panel.js` scenario below is the original three-row verification
> and would add `PANEL-*` rows.

The courier's own simulation follows the real road, so it is honest by
construction. A fraudulent trajectory is produced by the scripted probe, which
drives **one honest** and **one impossible** trajectory on the same model, same
session. Run it with `KEEP=1` so the three probe rows are still there when you
open the fleet table — by default the script deletes them, and then there is
nothing to show:

```bash
cd frontend
KEEP=1 node verify_fraud_panel.js     # ~75 s (60 s of it the real 10 s cadence: 6 fixes)
```

PowerShell: `$env:KEEP=1; node verify_fraud_panel.js`.

Then, as `admin@swift.com` → **Fleet overview**:

* the `PANEL-FRAUD` row carries an **AI alert** tag, `PANEL-HONEST` an **AI ok**
  tag, and a never-driven order carries **no tag at all** (three distinct
  states, not two);
* click the tag → **Trajectory risk** modal: the per-fix score curve, the
  threshold the decisions were taken against, "not proof of wrongdoing", and
  "Training data is synthetic".

Clean up after the demo with the **Delete** button on the three `PANEL-*` rows.
A run without `KEEP=1` cleans up after itself.

Same check standalone: `node verify_fraud_live.js` (runs ~7 min — a ~4 min honest
pass at the real cadence plus a ~2.5 min stall-then-teleport pass; it proves the
two verdicts disagree on one delivery and that only the fraudulent run trips the
badge's run rule).

Talking point: offline Python Random Forest → gzipped JSON → live Java scoring;
120 trees, threshold 0.775; Isolation Forest was built, measured and **rejected**.
The alert fires on a **run** (k=3 flagged fixes in a row, or one fix
≥ 0.97), so a single blip does not accuse anyone — the same rule drives the live
alert and the badge.

On the **independent-seed synthetic noisy holdout** (218 OSRM runs, same generator, heavier
noise than training), v2 reaches precision **0.647** / recall **0.530** / F1
**0.583** (95% cluster-bootstrap CI on F1: 0.543–0.622), versus v1
0.636 / 0.443 / 0.522. Under the shipped run rule, TPR is **80/98 (81.6%)** and
FPR **38/400 (9.5%)**. These labels are synthetic — the generator is shared, so
this is an independent seed check, not field validation.

Base-rate algebra (`ml/base_rate_report.json`): at 1% prevalence run-level
precision is **8.0%** (~11.5 false positives per true positive), at 5% **31.1%**,
at 20% **68.2%**. This is why the system is a human-review triage signal, never
an automatic fraud verdict; the 150-run field pilot is still 0/150
(see `docs/operations/FIELD_COLLECTION.md`).

Automatic run-rule alerts now go to **admin users only** (never the client
before human review). During a courier's concurrent **multi-stop round**, the
single-target `TRAJECTORY_ANOMALY` / `ROUTE_DEVIATION` signals are guarded:
scoring/breadcrumbs are skipped and the admin panel marks them `UNAVAILABLE`
(known v2 limitation). Dataset sizes differ by study: internal split **150 fraud
/ 60 honest** (5 patterns incl. PARKED_FAR); noisy holdout **158 fraud / 60
honest** (4 patterns; PARKED_FAR absent); run-rule audit **98 fraud / 400
honest** (tuned seed 111, reported seed 222 + 400 fresh honest; `k=3` / `0.97`).
See `ml/MODEL_V2.md` and dossier §8.4.

---

## 6. Assistant (~1 min) — `client1@swift.com`

Ask, in the chat widget:

* *How is the delivery price calculated?* → `max(15 MAD, ceil(5 × road distance in km))`; 15 MAD is a floor, not a base added on top; a 4 km trip costs **20 MAD**. The price is computed by `PricingService`, not the LLM.
* *Can I pay cash on delivery?* → no
* *What is the refund policy if my delivery is late?* → 10 % over 10 min, full
  refund over 45 min
* While a courier broadcasts: *How fast is my courier going and how far is
  he from my drop-off?* → live numbers (speed, metres, position age) from the
  movement trail + live position — try it mid-drive, then stop the broadcasts
  and ask again to hear the honest "no fresh position" instead of invention.

The eight static FAQ topics are answered by a deterministic fast path
(`FaqPolicyAnswerer`) before the LLM; the LLM/vector store/tools handle specific
orders and open-ended questions. Regression: **15/15**.

The 8 static FAQ answers are deterministic and immediate. For specific-order and
open-ended questions, the local LLM was measured with `llama3.1:8b`: first
(cold) answer **21.6 s**, warm **7.1 s** in the timed rehearsal. The default is
now `llama3.2:3b` (lighter, laptop-first); expect different timings — re-measure
on your machine. Zero cost, no external API.

---

## Run-of-show timing

| # | Segment | Mechanical | On stage |
| :- | :--- | :--- | :--- |
| 1 | CI + local health | — | ~2 min (browsing) |
| 2 | Security (first) | 2.6 s (two scripts) | ~1 min |
| 3 | Booking + auto-dispatch | 10.6 s (quote 0.3 s, pay 4.6 s) | ~1.5 min |
| 4 | Live tracking | 5.7 s (Live 4.7 s after Start) | ~1.5 min |
| 5 | AI movement-integrity panel | 78.8 s (script 65.8 s + panel) | ~1.5 min |
| 6 | Assistant | 7.2 s (warm) | ~1 min |
| | **Total** | **~105 s of actions** | **~8.5 min + talking** |

The difference between the two columns is the presenter talking and browsing;
the actions themselves were measured by `node rehearse_demo.js`.

---

## Full rehearsal

`frontend/rehearse_demo.js` plays the corrected order against the running stack:
it runs `verify_auth_hardening.js` and `verify_proof.js`, books a fresh order by
driving the real booking UI, starts the courier simulation, watches the client
map go Live, runs `verify_fraud_panel.js` with `KEEP=1`, checks the admin panel
tags and the score-curve modal, then asks the assistant a question. It cleans up
its own orders at the end and prints a per-phase timeline. **P0 revision run
(29 Dec 2026): 15/15 checks, ~103 s total** with Ollama warm (assistant 0.3 s;
booking quote 0.1 s, dispatch 2.1 s, live 4.5 s, fraud panel 17/17). Component
verifications also pass: preflight all pass, auth 11/11, proof 23/23, handover
12/12, fraud panel 17/17, auth E2E 15/15.

**P0 multi-stop guard caveat:** the fresh live-tracking order sits `IN_TRANSIT`
on one courier. Running the fraud probes on that courier while it is on tour
makes the guard suppress single-target scoring (the probe records no trail).
`rehearse_demo.js` now releases (deletes) the live-tracking order before the
fraud phase; in a manual demo, finish/delete the live order first or use
couriers with no other on-tour delivery.

---

## Friction found in rehearsal, and the fix

1. **Security last killed the admin tab.** `verify_auth_hardening.js` signs out
   admin. It is now segment 2, before any dashboard is opened.
2. **The fraud script deleted its own evidence.** `verify_fraud_panel.js` cleaned
   up its rows in `finally`, so opening **Fleet overview** after it showed
   nothing. It now accepts `KEEP=1` to leave the three probe rows in place.
3. **`Centre, Casablanca` is in Cameroon.** The free-text geocoder matched the
   Centre region; the route exceeded the 45-minute limit and checkout never
   opened. Book by clicking the map, or use full unambiguous addresses.
4. **A long reverse-geocoded address broke the insert.** Nominatim returns the
   full hierarchy in French + Arabic + Tifinagh, past the 255-character column,
   and the server surfaced it as a misleading **409 "a record already exists"**.
   Fixed: `LocationPicker` keeps the first few components and caps the label at
   200 characters, and `DeliveryRequest` bounds the address at 255 so any other
   client gets a clear 400.
5. **The courier simulation auto-completes at the destination** → a seeded
   `IN_TRANSIT` order is consumed. Book a fresh order per demo.
6. **The live courier sim cannot produce fraud** (it follows real roads). Fraud
   is shown with the scripted probe, which takes ~66 s — talk over it, or
   pre-run it with `KEEP=1` and present the resulting panel.
7. **Assistant cold start** is 20–40 s for the first question. Warm it in step 0.
8. **No external cloud dependency.** Deployment is self-hosted Docker Compose
   (`DEPLOY.md`); the stack does not rely on a PaaS. Run
   `scripts/demo_preflight.ps1` every morning and keep an offline backup video.
   Public tiles/geocoding can be unavailable — the coordinate fallback is in
   `docs/jury/OFFLINE_DEMO.md`.
9. **Multi-stop guard vs. fraud probes on P0.** A fresh live order left
   `IN_TRANSIT` on `courier2` made the fraud probe on `courier2` record 0/0
   (guard suppresses scoring). The rehearsal now deletes its live order before
   the fraud phase; do the same if running the scripts manually in sequence.
   `verify_fraud_panel.js` itself uses two different couriers (`courier1`
   honest, `courier2` fraud).

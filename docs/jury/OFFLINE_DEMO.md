# Exam-room & offline demo runbook

Goal: **the demo never depends on public Nominatim, OSM tiles, an external
cloud host or a stable Wi-Fi.** Everything core runs locally in Docker.

## 1. What works without internet

| Component | Offline? | Notes |
|---|---|---|
| PostgreSQL, Redis, Flyway | Yes | Local Docker containers |
| OSRM + Morocco map | Yes | Local container, prepared `osrm-data/` |
| Backend (integrity model, pricing, dispatch, proofs) | Yes | Model artifact baked in the jar; all data local |
| Frontend (Next.js) | Yes | `http://localhost:3000`; tiles may be blank/fallback |
| Mosquitto MQTT/TLS, InfluxDB, Prometheus | Yes | Local containers / `localhost:9090` |
| Ollama assistant | Yes, if models pulled | `ollama serve` + `llama3.2:3b` + `nomic-embed-text` |
| Public OSM tiles, Nominatim search/reverse | **No** | Calls time out after 3.5 s; booking still works via coordinates |
| Any external cloud host | **No** | Project is local/self-hosted; no cloud deployment is required |

## 2. Standard coordinates for the demo

Two points already used by the OSRM probe: **route ≈ 5,673 m (~5.7 km)** in
Casablanca, comfortably inside the 45-minute limit.

| Field | Paste this |
|---|---|
| Pickup | `33.58910, -7.63110` |
| Drop-off | `33.57310, -7.58980` |

`LocationPicker` accepts a pasted `lat, lng` pair directly: it sets the position
and uses the coordinate string as the address label, **without calling
Nominatim**. A map click also falls back to the coordinate label if reverse
geocoding fails, so the order is never blocked by an empty address field.
Address search still works when internet is available; it is an enrichment, not
a dependency.

## 3. Booking offline (step by step)

1. Sign in as `client1@swift.com` → **My deliveries** → **New delivery**.
2. Description: e.g. `Offline demo parcel`.
3. **Pickup**: paste `33.58910, -7.63110` into the address box (or click the map
   — coordinates are set immediately, label falls back if needed).
4. **Drop-off**: paste `33.57310, -7.58980`.
5. **Continue to payment** — quote is computed server-side by the local OSRM.
6. Confirm payment (simulated) → order is created, captured and auto-dispatched.
7. For visual map comfort, prefer a phone hotspot if available; if tiles are
   blank, markers/polylines still use the real coordinates but the backup video
   is clearer for the jury.

## 4. Internet / hotspot plan

- No cloud host is used: the stack is local/self-hosted. The internet only
  helps for public map tiles and address search.
- Test the phone hotspot on the exam laptop **the day before**.
- If online: tile/search enrichments are available; keep working on `localhost`.
- If offline: use the coordinate fallback above; run the whole demo locally and
  show CI evidence from screenshots/backup video.
- Never type an address expecting suggestions when Nominatim may be blocked;
  use the coordinates above.

## 5. Backup video (record before the exam, after code freeze)

Record locally (e.g. 3–5 minutes, 1080p, browser zoom comfortable for the
room), with voice-over or captions, covering the golden path:

1. Login + booking with local OSRM quote + simulated payment + auto-dispatch.
2. Courier starts delivery; live tracking reaches `Live`.
3. Integrity panel: honest vs flagged run, score curve + 8 signals, admin
   confirm/dismiss.
4. Handover code / proof seal + chain verification.
5. Optional 30 s: CI green + `/actuator/prometheus` + MQTT/TLS fix.

Save `backup-demo.mp4` in at least three places: laptop `Videos/`, USB stick,
phone. **Play it once in airplane mode** to prove it works offline. Keep the
screenshots in `docs/presentation/.../preuves/` and this markdown pack as the
paper fallback.

## 6. Exam-morning checklist

```powershell
# 1. Start Docker Desktop (wait for "Engine running")
# 2. One-command readiness check (all local, no internet required)
powershell -ExecutionPolicy Bypass -File scripts/demo_preflight.ps1

# 3. Optional: warm the assistant if you plan to show it
#    (needs Ollama running and models pulled)
```

- [ ] `DEMO PREFLIGHT: ALL CHECKS PASSED` (120 trees, OSRM, 7 services, accounts, SSE token rejection)
- [ ] Hotspot tested; Render tabs warmed **or** offline plan chosen
- [ ] Backup video tested offline on laptop
- [ ] Fresh demo order booked (or coordinates sheet ready)
- [ ] Keycloak stopped (local JWT mode), `oidc-config` shows `enabled:false` unless OIDC demo is planned
- [ ] Browser zoom / projection checked; login tabs for admin, courier1, client1 ready

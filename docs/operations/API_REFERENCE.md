# SwiftDeliver API Reference

REST API exposed by the Spring Boot backend.
Base URL: `/api/v1` — in the browser this is reached through the Next.js proxy
(`/api/*` is rewritten to the backend, see `frontend/next.config.mjs`).

**Authentication.** All endpoints except `/auth/register`, `/auth/login` and
`/auth/verify` require `Authorization: Bearer <token>`. Role-scoped paths return
`403` for a valid token with the wrong role.

**Request correlation.** Every response carries an `X-Request-Id` header: a
safe caller-supplied `[A-Za-z0-9._-]{1,64}` value is echoed, otherwise a UUID is
generated. The same id appears in backend logs as `[requestId]`. See
`docs/operations/OBSERVABILITY.md`. Metrics/health for Prometheus live on the
separate management port (`/actuator/health`, `/actuator/prometheus`, default
9090), not under `/api/v1`.

**Errors.** Failures return a consistent envelope:

```json
{
  "status": 400,
  "error": "Invalid request",
  "message": "Human-readable explanation",
  "timestamp": "2026-09-27T18:42:11.123"
}
```

| Situation | Status |
| :--- | :--- |
| Validation failure | 400 |
| Missing / invalid JWT | 401 |
| Valid token, wrong role | 403 |
| Unknown ID, or a delivery belonging to someone else | 400 |
| Unmapped path | 404 |
| Wrong HTTP verb on a real path | 405 |
| Routing engine (OSRM) unreachable | 503 |

---

## 🔒 Authentication

### `POST /auth/register`
Creates an account. **Self-service signup may only create a `CLIENT` or a
`LIVREUR`.** A request for `ADMIN` is rejected with `400` — the role is
client-controlled, so accepting it would let anyone take over the platform.
Administrator accounts are granted out of band.

* **Body**:
  ```json
  {
    "email": "user@example.com",
    "password": "password123",
    "role": "CLIENT"
  }
  ```
  * `password` — 8–100 characters
  * `role` — required, one of `CLIENT` or `LIVREUR`

* **Response (201 CREATED)**: `String` confirmation message.

### `POST /auth/login`
Authenticates a user and returns a JWT.
* **Body**: `{ "email": "...", "password": "..." }`
* **Response (200 OK)**:
  ```json
  { "token": "eyJhbGciOiJIUzI1NiJ9...", "email": "user@example.com", "role": "CLIENT" }
  ```

### `GET /auth/verify?token=...`
Confirms an email-verification token. Tokens expire after 24 hours.

---

## 👤 User management
*Require `Authorization: Bearer <token>`.*

### `GET /users/me`
Profile of the authenticated user.

### `PUT /users/me`
Updates the profile. Accepts exactly `firstName`, `lastName`, `phoneNumber`,
`defaultAddress`, `avatarUrl` — the role is not among them, so this endpoint
cannot be used to escalate privileges.

---

## 👤 Client endpoints
*Require `ROLE_CLIENT`.*

### `GET /client/deliveries`
All deliveries belonging to the authenticated client, newest first.

### `POST /client/deliveries/quote`
**Prices a delivery without creating it.** The server calls OSRM for the real
road route and returns the figure the order will be charged. The client never
supplies a price; the value shown here is the value stored on creation.

* **Body**: same shape as `POST /client/deliveries`.
* **Response (200 OK)**:
  ```json
  {
    "distanceKm": 3.42,
    "durationSeconds": 812,
    "price": 30.0,
    "congestionFactor": 1.4,
    "exceedsTimeLimit": false,
    "maxDurationSeconds": 2700
  }
  ```
  Pricing is `max(15 MAD, ceil(km × 5 MAD))`. `durationSeconds` is the raw OSRM
  duration multiplied by the rush-hour factor from `TrafficModel`.
  `exceedsTimeLimit` is true when the route cannot be served inside 45 minutes.

### `POST /client/deliveries`
Creates the order. The server re-computes the price itself and rejects the
request if the route exceeds the 45-minute limit. The order is created as
`PENDING_PAYMENT`; it is **not** yet dispatched.

* **Body**:
  ```json
  {
    "description": "2 small boxes",
    "pickupAddress": "1 Rue Ibn Batouta, Casablanca",
    "dropoffAddress": "41 Boulevard d'Anfa, Casablanca",
    "pickupLat": 33.5731,
    "pickupLng": -7.5898,
    "dropoffLat": 33.5891,
    "dropoffLng": -7.6311
  }
  ```
  All four coordinates are **required** — the order cannot be priced without
  them. Addresses are free text and are not geocoded server-side.

* **Response (201 CREATED)**: `DeliveryDTO` with `status = PENDING` and
  `paymentStatus = PENDING_PAYMENT`.

### `PATCH /client/deliveries/{id}/pay`
**Captures payment.** This is the step that makes the order count as revenue
*and* the step that hands it to the auto-dispatcher. Only after this succeeds
does the delivery move to `ASSIGNED` and a courier get reserved — so a failed
checkout cannot occupy delivery capacity.

* **Response (200 OK)**: `DeliveryDTO` with `paymentStatus = PAID` and, if a
  courier was available, `status = ASSIGNED`.
* Returns `400` if the order is not awaiting payment, or does not belong to the
  caller.

### `PATCH /client/deliveries/{id}/cancel`
Cancels a delivery while it is still `PENDING`. Sets `paymentStatus` to `REFUNDED`
if money had been captured, or `VOIDED` if it had not. Rejects with `400`
otherwise, including when the delivery belongs to another client.

### `GET /client/deliveries/{id}/location`
Last broadcast courier position, read from Redis. Returns `404` once the key has
expired (30-second TTL), which is how the client detects that tracking stopped.
Ownership is checked: a delivery belonging to another client answers exactly as
one that does not exist, so the endpoint cannot be used to test whether a
guessed delivery id is real.

### `POST /client/deliveries/{id}/rate`
Rates a delivered order (`rating` 1–5, optional `reviewComment`). Rejected if
the delivery is not `DELIVERED`, is not the caller's, or has already been rated.

### `GET /client/deliveries/{id}/handover-code`
Rotating handover code shown to the client at the door. Returns
`{ "code": "123456", "expiresAt": <epoch seconds>, "periodSeconds": 30 }`.
The code is HMAC-derived per delivery and per 30-second time step (TOTP-style);
the server accepts the current step ±1 for clock skew plus the legacy static
code. Refused once the order is `DELIVERED` or `CANCELLED`.

### `DELETE /client/deliveries/{id}`
Permanently removes one of the caller's own `DELIVERED` or `CANCELLED` orders.
Returns `204`.

### `POST /client/chat`
Sends a message to the local assistant. The eight static FAQ topics
(delay/refund, cold chain, damaged items, payment, coverage, pricing,
cancellation, phone) are answered by a deterministic fast path before the LLM;
the local LLM/vector store and ownership-checked tools handle specific orders
and open-ended questions. Pricing is never calculated by the LLM.

* **Body**: `{ "message": "Where is my order?" }`
* **Response (200 OK)**: `{ "response": "..." }`

---

## 🚚 Courier endpoints
*Require `ROLE_LIVREUR`.*

### `GET /courier/deliveries`
Deliveries assigned to the authenticated courier, newest first.

### `GET /courier/deliveries/stats`
The caller's own track record, for the stats panel above their round. Derived
from the deliveries they were assigned, because the schema has no courier
profile to hold it.

```json
{
  "totalDeliveries": 3,
  "completedDeliveries": 2,
  "activeDeliveries": 1,
  "cancelledDeliveries": 0,
  "ratingCount": 1,
  "averageRating": 5.0
}
```

`averageRating` is `null` when nothing has been rated, so "no data" stays
distinguishable from a genuine zero-star score. It is averaged over the **rated**
deliveries only: including unrated orders as zeros would report a courier with
one 5-star review and two unrated orders as 1.7.

`activeDeliveries` counts `ASSIGNED`, `IN_TRANSIT` **and** `ARRIVED`. An order at
the door is still in the courier's hands: excluding `ARRIVED` made it disappear
from both "in progress" and "completed" during the handover, exactly when the
courier is looking at the screen.

There is no id parameter, so a courier cannot read another courier's numbers.

### `PATCH /courier/deliveries/{id}/status`
Advances an assigned delivery. Valid targets: `ASSIGNED`, `IN_TRANSIT`,
`DELIVERED`. Rejected if the delivery is not assigned to the caller.

### `PATCH /courier/deliveries/{id}/location`
Broadcasts the courier's position for one delivery. Requires the delivery to be
assigned to the caller and in `IN_TRANSIT` or `ARRIVED`. Writes the latest
position to Redis with a 30-second TTL (read by the REST location endpoints via
short polling), scores the fix with the in-process trajectory model, and
optionally records it in InfluxDB (off by default in Compose).

**Multi-stop guard (known v2 limitation):** if the courier has another delivery
on tour (`IN_TRANSIT` or `ARRIVED`; planned `ASSIGNED` stops alone do not
trigger the guard), the single-target model and route breadcrumb are skipped
for this fix: only the latest position is stored, and the admin integrity panel
marks `TRAJECTORY_ANOMALY` / `ROUTE_DEVIATION` as `UNAVAILABLE` (multi-stop
note). This avoids flagging honest interleaved rounds against one drop-off; a
proper multi-stop-aware model is post-exam work. A single on-tour delivery can
still be scored while other orders are merely `ASSIGNED`.

* **Body**: `{ "latitude": 33.5731, "longitude": -7.5898, "source": "FIELD" }`
  `source` is optional and defaults to `FIELD`; the dashboard simulator sends
  `SIMULATED`, which is stored but never counted toward the 150 field runs.
  `source` is client-supplied provenance metadata, not a cryptographic
  attestation — a pilot must not trust it for field eligibility without a
  server-enforced field mode/attestation. See [`FIELD_COLLECTION.md`](FIELD_COLLECTION.md).

### `GET /courier/deliveries/optimize?lat=..&lng=..`
Solves the round for the courier's `ASSIGNED` + `IN_TRANSIT` deliveries.

* **Response (200 OK)**:
  ```json
  {
    "totalTimeSeconds": 1602,
    "routeLog": ["Start (Courier Location)", "Pickup: ...", "Dropoff: ...", "End"],
    "orderedWaypoints": [
      { "deliveryId": "uuid", "type": "PICKUP", "latitude": 33.57, "longitude": -7.58, "description": "...", "step": 1 }
    ]
  }
  ```

> **Note on droppable stops.** Each pickup and drop-off is registered with the
> solver as a *disjunction*, so the solver may omit a stop rather than report an
> infeasible set. A non-empty route therefore does **not** prove that a given
> delivery fits — callers must check that the delivery's own ID appears in
> `orderedWaypoints`. The auto-dispatcher does exactly this.

---

## 🛡️ Admin endpoints
*Require `ROLE_ADMIN`.*

### `GET /admin/deliveries`
Every delivery on the platform.

### `PATCH /admin/deliveries/{id}/assign`
Manually assigns a delivery to a courier. Exists for orders needing
intervention; normal assignment is automatic on payment capture.

* **Body**: `{ "courierId": "uuid-of-courier" }`

### `PATCH /admin/deliveries/{id}/status`
Admin status override: moves any delivery to any state (`PENDING`,
`ASSIGNED`, `IN_TRANSIT`, `DELIVERED`, `CANCELLED`) with no courier-ownership
check. Both client and courier are notified, and the override is logged
server-side, so it never happens silently.

* **Body**: `{ "status": "IN_TRANSIT" }`

### `DELETE /admin/deliveries/{id}`
Force-removes a delivery in any state, including `PENDING`, `ASSIGNED` and
`IN_TRANSIT`. Logged server-side with the prior status and payment state.
Returns `204`. (Clients may only delete their own `DELIVERED`/`CANCELLED`
orders via `DELETE /client/deliveries/{id}`.)

### `GET /admin/deliveries/{id}/location`
Last known courier position for oversight. `204` if expired.

### `GET /admin/deliveries/{id}/proof`
Re-derives the delivery's seal from the stored row and reports whether it still
holds. The seal is an HMAC-SHA256 computed under a key derived from the server
secret when the courier confirmed delivery, so neither the client nor the
courier can recompute it — which is what makes it evidence rather than a checksum.

```json
{
  "verified": true, "verifiable": true,
  "deliveredAt": "2026-09-30T22:52:49.863559",
  "deliveredLat": 33.5891, "deliveredLng": -7.6311,
  "distanceM": 0, "proof": "680d34d3…"
}
```

`verified` is the result of re-deriving the seal now, not a stored flag.
Returns `409` when the delivery was never sealed, rather than `200` with
`verified: false`: an unsealed delivery is not a forged one.

### `GET /admin/deliveries/proof-chain`
Walks the whole seal chain and reports `{ ok, sealed, tombstones, brokenAt, reason }`.

### `GET /admin/deliveries/proof-chain/anchor`
Compact chain head for external anchoring: `{ ok, headHash, lastSeq, sealed,
tombstones, brokenAt, reason, checkedAt }`. The scheduled workflow
`.github/workflows/chain-anchor.yml` runs `scripts/anchor_chain.py` and appends
this tuple to `docs/architecture/chain-anchors.jsonl`; a rewritten database
chain is then detectable (sequence going backwards, or same sequence with a
different hash).

### `GET /admin/deliveries/{id}/gps-history?limit=200`
GPS fixes of one delivery replayed from the InfluxDB time series (`gps_fix`
measurement): `{ deliveryId, enabled, count, points: [{ at, lat, lng,
speedMps, score, flagged }] }`. Empty `points` when the store is disabled or
unreachable.

> **Access control:** resource endpoints enforce attribute-based rules
> (`security/AbacPolicy.java`): ownership, assignment and delivery state on top
> of the role gate. See [`../architecture/ABAC.md`](../architecture/ABAC.md).

> **Naming (legacy):** the paths below and the `fraud` JSON field keep their
> original names for compatibility. They mean **trajectory anomaly**, not a
> fraud finding. See `../GLOSSARY.md`; Phase 2 will rename them.

### `GET /admin/deliveries/fraud-trails`
Summaries of every delivery currently present in the Redis movement trail (legacy key `fraude:score:*`). One
request for the fleet table; each summary carries `deliveryId`, `flagged`
(applying `RunRule`: k=3 consecutive fixes OR one fix ≥0.97), `flaggedFixes`,
`totalFixes`, `flaggedPercent`, `peakScore`, `lastScore`, `threshold` and
`lastFixAt`.

### `GET /admin/deliveries/{id}/fraud-trail`
The full score curve for one delivery, oldest fix first. Each point carries
`at`, `score`, `fraud`, `speedMps`, `stallSeconds`, `distanceToTargetM` and
`threshold`. Returns `409` when the delivery was never scored, rather than a
flat curve that would pretend the model saw it.

### `GET /admin/deliveries/trajectory-reviews`
Every saved admin review, newest first. A review is the human label for a
flagged trajectory: `decision` is `CONFIRMED`, `DISMISSED` or `ESCALATED`, and
the row also carries `note`, `reviewedBy`, `reviewedAt` plus the trail snapshot
taken when the decision was saved (`flagged`, `flaggedFixes`, `totalFixes`,
`peakScore`, `threshold`).

### `GET /admin/deliveries/{id}/trajectory-review`
The saved review for one delivery, or `404` when no decision has been saved.

### `PUT /admin/deliveries/{id}/trajectory-review`
Upserts the admin's decision for a scored delivery. The reviewer is the
authenticated admin principal, never a request field.

```json
{ "decision": "CONFIRMED", "note": "courier called; GPS tunnel at 14:02" }
```

Returns the saved review. `400` when `decision` is invalid or `note` exceeds 500
characters; `409` when the delivery has no scored trail — a label must refer to
evidence that existed.

Label mapping for exports: `CONFIRMED` → positive (anomaly real), `DISMISSED` →
negative (false alarm), `ESCALATED` → pending. Rows are listed by
`scripts/trajectory_reviews_export.sql`.

### `GET /admin/deliveries/{id}/integrity-signals`
Rule-based evidence for one delivery, **separate from but not mutually
independent of** the movement model (several signals read the same GPS data).
Each signal carries a `code`, `label`, `state` (`RAISED`, `CLEAR`, `NEUTRAL`,
`UNAVAILABLE`) and a human-readable `detail`; the response also has `raised[]`,
`raisedCount` and `availableCount`. While the courier has another delivery on
tour (IN_TRANSIT/ARRIVED — multi-stop round), `TRAJECTORY_ANOMALY` and
`ROUTE_DEVIATION` are `UNAVAILABLE` with an explicit multi-stop explanation (v2
limitation). Planned ASSIGNED stops alone do not trigger the guard.

| Signal | Source | Raised when |
|---|---|---|
| `TRAJECTORY_ANOMALY` | Redis score trail + `RunRule` | run rule fired (`k=3` OR one fix ≥0.97); UNAVAILABLE during a multi-stop round |
| `ROUTE_DEVIATION` | Redis breadcrumb trail vs OSRM route | furthest fix > 400 m off-route, or path > 1.8× the OSRM distance; UNAVAILABLE during a multi-stop round |
| `COMPLETION_DISTANCE` | sealed proof `proofDistanceM` | completed > 500 m from the dropoff |
| `HANDOVER_CODE` | `codeVerified` on the seal | clear if a code was verified; neutral if proximity rule applied |
| `PROOF_SEAL` | HMAC re-derivation via `getProof` | marked `DELIVERED` without a seal, or seal mismatch |
| `CUSTOMER_RATING` | customer rating / comment | rating ≤ 2/5 |
| `COURIER_HISTORY` | prior `trajectory_reviews` for the courier | any prior `CONFIRMED` review |
| `COURIER_BASELINE` | courier's own median detour ratio from prior snapshots | current detour ≥ 1.5× their median, with ≥ 3 prior runs |

`UNAVAILABLE` means there was no evidence to check (trail expired, not sealed,
no rating, no courier, no prior reviews) and is excluded from `availableCount`.
`404` for an unknown delivery. Interpretation and limits:
[`../ai/INTEGRITY_SIGNALS.md`](../ai/INTEGRITY_SIGNALS.md).

### `POST /admin/fraud/predict`
Direct, admin-only scoring of one known feature vector. This is a per-fix score,
not a run-level verdict; the run rule (`k=3` OR `≥0.97`) is applied above it.
The eight features are the same ones the live GPS path computes.

```json
{
  "speedMps": 47.5,
  "accelMps2": 3.82,
  "distanceToTargetM": 627.1,
  "progressRatio": 0.815,
  "headingChangeDeg": 100.78,
  "targetBearingErr": 165.3,
  "stallSeconds": 10.0,
  "progressRate": -42.06
}
```

Response:

```json
{
  "score": 0.99567,
  "threshold": 0.775,
  "fraud": true,
  "trees": 120,
  "synthetic": true
}
```

`403` for a non-admin token; `400` when a feature is missing. `synthetic:true`
is deliberate: the training data is synthetic and no field run exists yet.

### `GET /admin/deliveries/couriers/{courierId}/route?lat=..&lng=..`
The optimised round for one courier, same solver as the courier endpoint.

### `GET /admin/deliveries/stats`
Platform metrics.
```json
{
  "totalUsers": 16, "totalDeliveries": 7, "completedToday": 0,
  "averageRating": 0.0, "activeDeliveries": 7, "totalRevenue": 177.0
}
```
`totalRevenue` sums orders whose `paymentStatus` is `PAID` only — orders awaiting
payment, voided orders and refunds are excluded.

`activeDeliveries` counts `ASSIGNED`, `IN_TRANSIT` and `ARRIVED`, matching the
courier endpoint, so the platform tile does not dip while a courier completes a
handover at the door.

### `GET /admin/deliveries/activities`
The ten most recent platform events, for the activity feed.

### `GET /admin/users`
All accounts, for the user-management table. Each account carries its delivery
track record, so a dispatcher can see a courier's standing without opening the
deliveries list.

```json
{
  "id": "…", "email": "courier1@swift.com", "role": "LIVREUR", "verified": true,
  "totalDeliveries": 3, "deliveredDeliveries": 2,
  "ratingCount": 1, "averageRating": 5.0
}
```

`averageRating` is `null` for clients and admins, and for couriers with nothing
rated yet. The aggregates come from a single `GROUP BY courier` query rather
than one per row. These are the same numbers `GET /courier/deliveries/stats`
returns for that courier.

### `GET /admin/users/couriers`
Accounts with the `LIVREUR` role.

---

## 🔔 Notifications
*Require `Authorization: Bearer <token>`. The SSE stream is consumed with
`fetch()` so the JWT stays in the `Authorization` header; query-string tokens
(`?token=`) are rejected. An open SSE stream is not re-validated mid-stream
(it survives logout/expiry until the 1 h emitter timeout).*

**Alert routing (P0):** when the trajectory run rule fires, the backend
notifies **ADMIN users only** (internal triage notification). Clients are not
told that a delivery is “under review” before a human review decision; this
removes premature stigma/alarm at ~8% base-rate precision.

| Method | Path | Purpose |
| :--- | :--- | :--- |
| `GET` | `/notifications/stream` | SSE stream of live notifications |
| `GET` | `/notifications` | Historical list for the caller |
| `GET` | `/notifications/unread-count` | `{ "count": 5 }` |
| `PUT` | `/notifications/{id}/read` | Mark one read (`204`) |
| `PUT` | `/notifications/read-all` | Mark all read (`204`) |

---

## 📦 Data models

### `DeliveryDTO`
```json
{
  "id": "d290f1ee-6c54-4b01-90e6-d701748f0851",
  "description": "2 small boxes",
  "pickupAddress": "1 Rue Ibn Batouta, Casablanca",
  "dropoffAddress": "41 Boulevard d'Anfa, Casablanca",
  "status": "ASSIGNED",
  "clientEmail": "client@example.com",
  "courierEmail": "courier@example.com",
  "courierId": "uuid",
  "pickupLat": 33.5731, "pickupLng": -7.5898,
  "dropoffLat": 33.5891, "dropoffLng": -7.6311,
  "courierLatitude": 33.574,
  "courierLongitude": -7.590,
  "rating": null,
  "reviewComment": null,
  "price": 30.0,
  "paymentStatus": "PAID",
  "createdAt": "2026-09-27T18:42:11",
  "updatedAt": "2026-09-27T18:42:12"
}
```

`courierLatitude` / `courierLongitude` are populated only while the delivery is
`IN_TRANSIT` and a fresh position exists in Redis.

### State machines

**Delivery status** (`DeliveryStatus`) — the operational lifecycle:

```
PENDING ──► ASSIGNED ──► IN_TRANSIT ──► DELIVERED
   │                                                 
   └──────────► CANCELLED ◄──────────────────────────┘
```

`CANCELLED` is reachable from `PENDING` by the client, or by an administrator
from a terminal state. A `PENDING_PAYMENT` order can still be cancelled
because it has not yet been dispatched.

**Payment status** (`PaymentStatus`) — a separate axis, and the one revenue
depends on:

| Value | Meaning |
| :--- | :--- |
| `PENDING_PAYMENT` | Order created, money not yet captured |
| `PAID` | Captured. **The only state counted as revenue.** |
| `VOIDED` | Cancelled before any money was captured |
| `REFUNDED` | Cancelled after capture; money returned |

The two axes are independent by design: a delivered order is `DELIVERED` +
`PAID`, and a failed checkout is `PENDING` + `PENDING_PAYMENT` — representable
without inflating revenue.

### Coordinate reference

All example coordinates are in **Casablanca, Morocco**, which is the platform's
stated operating area (the FAQ documents coverage as Casablanca).

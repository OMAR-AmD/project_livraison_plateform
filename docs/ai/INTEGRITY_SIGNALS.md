# Separate integrity signals

The trajectory model reads only GPS movement. It is trained on synthetic data
and cannot tell an honest courier in a tunnel from a spoofer. The admin modal
therefore shows a second, rule-based panel: facts the platform actually recorded
about a delivery, **independent of the model**.

They are **not mutually independent**: several signals read the same GPS data
(e.g. trajectory anomaly and route deviation). Do not count `raisedCount` as if
each entry were separate evidence; read each detail and state.

This is **not a new score**. Each signal has a state and a sentence explaining
it, so an admin can see whether the trajectory anomaly is corroborated by
something else.

## Multi-stop guard (P0)

The v2 model and route-deviation signal assume a single target (this delivery's
drop-off and direct pickup→drop-off route). An OR-Tools round may interleave
several active deliveries. While a delivery is on tour (`IN_TRANSIT` or
`ARRIVED`) and the courier has **another delivery on tour** (`IN_TRANSIT` or
`ARRIVED`; planned `ASSIGNED` stops alone do not trigger the guard), both
`TRAJECTORY_ANOMALY` and `ROUTE_DEVIATION` are returned as `UNAVAILABLE` with an
explicit multi-stop explanation; fixes during that round store only the live
Redis position (no single-target score, breadcrumb or alert). A multi-stop-aware
model is post-exam work; terminal deliveries keep their recorded snapshots
visible. (Design note: the guard was narrowed from "any active delivery" to
"another on-tour delivery" after the demo verification with three planned probe
orders showed too broad a guard suppressed legitimate single-target scoring.)

## States

| State | Meaning |
|---|---|
| `RAISED` | the evidence is a concern |
| `CLEAR` | the evidence was checked and points the other way |
| `NEUTRAL` | the evidence exists but is neither for nor against |
| `UNAVAILABLE` | there was nothing to check (not sealed, trail expired, no rating, no courier, no prior reviews) |

`raisedCount` and `availableCount` summarise the panel. A delivery with
`availableCount = 0` has no independent evidence — that is not a clean bill of
health.

## Signals

| Code | Source on the delivery | Raised when |
|---|---|---|
| `TRAJECTORY_ANOMALY` | Redis score trail + `RunRule` | run rule fired (`k=3` consecutive flagged fixes OR one fix ≥ 0.97); `UNAVAILABLE` during a live multi-stop round (guard) |
| `ROUTE_DEVIATION` | Redis breadcrumb trail (`trajet:path:*`) vs OSRM route from pickup to dropoff, with a durable `route_deviation_snapshots` row written at completion | furthest fix > 400 m from the route, or recorded path > 1.8× the OSRM distance; `UNAVAILABLE` during a live multi-stop round; 120-fix/6 h trail can truncate long runs |
| `COMPLETION_DISTANCE` | sealed proof `proofDistanceM` | completed more than 500 m from the dropoff (`DeliveryProofService.MAX_DELIVERY_DISTANCE_M`); only possible with a verified handover code, so read it with `HANDOVER_CODE` (a code-verified far completion may be legitimate/forwarded) |
| `HANDOVER_CODE` | `codeVerified` on the seal | clear when a code was verified; neutral when the proximity rule sealed it; unavailable when unsealed (context, never raises; rotating code can be forwarded) |
| `PROOF_SEAL` | HMAC re-derivation via `DeliveryService.getProof` | marked `DELIVERED` with no sealed proof, or the seal no longer matches its fields (detects record tampering/admin override, not courier behaviour; no decay) |
| `CUSTOMER_RATING` | `rating` / `reviewComment` | customer rated the delivery ≤ 2/5 (a complaint, not proof; can reflect delay/handover) |
| `COURIER_HISTORY` | prior rows in `trajectory_reviews` for the same courier | any prior `CONFIRMED` review (no decay window yet — post-exam improvement); `CLEAR` when there are only dismissed reviews |
| `COURIER_BASELINE` | per-courier UEBA: this run's detour ratio vs the courier's own median over prior **FIELD** `route_deviation_snapshots` | current detour ratio ≥ 1.5× the courier's median (and > 1.0), with at least 3 prior real field runs; `CLEAR` within 1.2×; simulated runs never form or get judged by a field baseline (`NEUTRAL`) |

## Per-courier baseline (UEBA-lite)

Global thresholds judge every courier by the same rule. `COURIER_BASELINE`
compares the current run's detour ratio with the median of the courier's own
**real field** runs (`route_deviation_snapshots` with `data_source = FIELD`,
written at completion when the breadcrumbs came from the real phone GPS).

- At least **3 prior FIELD runs** are required; below that the signal is
  `NEUTRAL` and says how many field runs exist, mentioning that any
  simulated/demo runs are present but **not used** as a field baseline.
- The current run must also be FIELD-sourced; a simulated run is never judged
  against the field baseline (`NEUTRAL`: "SIMULATED-sourced, not a field run").
- With a real baseline: `RAISED` at ≥1.5× the courier's median (and >1.0),
  `CLEAR` at ≤1.2×, `NEUTRAL` between the two.

A simulated run can never raise or clear a courier's field baseline: until a
real field pilot exists (field collection 0/150, `FIELD` source only from a
consenting real phone), this signal stays provisional-neutral by design.
That is the honest limit — the fix is a real pilot, not more code.

## Route deviation

Every `IN_TRANSIT` or `ARRIVED` broadcast (when not in a concurrent multi-stop
round) writes a coordinate breadcrumb (`lat`, `lng`, `at`, `source`) to Redis
under `trajet:path:{deliveryId}` — same 6-hour TTL and **120-fix cap** as the
score trail. At 1 fix/10 s that is only 20 minutes of a 45-minute promise; early
anomalies can be trimmed and a long path can be partial. `source` is
client-supplied provenance (`FIELD`, `SIMULATED`, `MQTT`, `API`) for field
baselining, not a cryptographic attestation; the service stores a `FIELD`
snapshot only when every breadcrumb is `FIELD`, and labels a simulated or
unverified path as provisional in the signal detail.
When the admin opens a delivery, the signal fetches the OSRM route from pickup
to dropoff and compares the recorded path against it:

- **max deviation** — how far the furthest fix is from the route polyline;
- **detour ratio** — recorded path length ÷ OSRM route distance.

It is `RAISED` above 400 m off-route or a 1.8× detour (wide tolerances, so a
legitimate parallel street is not flagged), `CLEAR` within both bounds,
`NEUTRAL` under 200 m of movement, and `UNAVAILABLE` when there is no breadcrumb
trail (never driven or expired after 6 h), no dropoff coordinate, or OSRM is
unreachable. **At completion the measured numbers are stored in
`route_deviation_snapshots`**, so the signal keeps reading `RAISED`/`CLEAR`
after the 6 h Redis breadcrumbs expire. Without a snapshot, or for a delivery
that never broadcast, the signal reads `UNAVAILABLE` rather than guessing.

## Endpoint

`GET /api/v1/admin/deliveries/{id}/integrity-signals` (ADMIN only) returns the
same list rendered by the admin modal. See
[`../operations/API_REFERENCE.md`](../operations/API_REFERENCE.md).

## Honest limits

- **Signals are separate checks, not mutually independent evidence** (most read
  the same GPS stream). Proof seal detects record tampering, not courier
  behaviour; handover code is context (and forwardable); completion distance can
  be legitimate with a verified code; `COURIER_HISTORY` has no decay yet.
- **No real courier pilot yet.** Field collection remains `0/150`; the labels
  that do accumulate come from admin reviews of demo/synthetic runs.
- **Route deviation needs a live breadcrumb trail.** It is only measurable while
  the Redis `trajet:path:*` key is alive (6 h) and the courier was broadcasting
  in `IN_TRANSIT`. After expiry, or for a delivery that never broadcast, the
  signal reads `UNAVAILABLE` rather than guessing.
- **Rating is weak.** A low rating can reflect food, delay or handover, not
  courier fraud; it is shown as one complaint among several facts.
- **Completion distance is one point in time.** It says where the courier was
  when the seal was written, not where the route went.
- The panel answers "what else do we know?", not "is this fraud?".

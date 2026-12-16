# Independent integrity signals

The trajectory model reads only GPS movement. It is trained on synthetic data
and cannot tell an honest courier in a tunnel from a spoofer. The admin modal
therefore shows a second, rule-based panel: facts the platform actually recorded
about a delivery, independent of the model.

This is **not a new score**. Each signal has a state and a sentence explaining
it, so an admin can see whether the trajectory anomaly is corroborated by
something else.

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
| `TRAJECTORY_ANOMALY` | Redis score trail + `RunRule` | run rule fired (`k=3` consecutive flagged fixes OR one fix ≥ 0.97) |
| `COMPLETION_DISTANCE` | sealed proof `proofDistanceM` | completed more than 500 m from the dropoff (`DeliveryProofService.MAX_DELIVERY_DISTANCE_M`); only possible with a verified handover code |
| `HANDOVER_CODE` | `codeVerified` on the seal | clear when a code was verified; neutral when the proximity rule sealed it; unavailable when unsealed |
| `PROOF_SEAL` | HMAC re-derivation via `DeliveryService.getProof` | marked `DELIVERED` with no sealed proof, or the seal no longer matches its fields |
| `CUSTOMER_RATING` | `rating` / `reviewComment` | customer rated the delivery ≤ 2/5 (a complaint, not proof) |
| `COURIER_HISTORY` | prior rows in `trajectory_reviews` for the same courier | any prior `CONFIRMED` review; `CLEAR` when there are only dismissed reviews |

## Endpoint

`GET /api/v1/admin/deliveries/{id}/integrity-signals` (ADMIN only) returns the
same list rendered by the admin modal. See
[`../operations/API_REFERENCE.md`](../operations/API_REFERENCE.md).

## Honest limits

- **No real courier pilot yet.** Field collection remains `0/150`; the labels
  that do accumulate come from admin reviews of demo/synthetic runs.
- **Route deviation vs OSRM is not a signal here.** The platform does not keep
  GPS breadcrumbs once the Redis score trail expires, and the trail stores
  features/scores rather than coordinates. Measuring actual-route deviation
  would need a persisted path or the opt-in field collector.
- **Rating is weak.** A low rating can reflect food, delay or handover, not
  courier fraud; it is shown as one complaint among several facts.
- **Completion distance is one point in time.** It says where the courier was
  when the seal was written, not where the route went.
- The panel answers "what else do we know?", not "is this fraud?".

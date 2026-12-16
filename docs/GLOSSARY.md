# Naming: anomaly, exception, suspicion, fraud

The project ships a **trajectory integrity model**. It does not detect fraud.
This page exists because that distinction was previously blurred in the UI and
docs, and an engineer rightly objected.

## Four levels — never collapse them

| Level | Question answered | Produced by | What it is not |
|---|---|---|---|
| **Anomaly** | Is this movement physically plausible and consistent with approaching the target? | the model (`movement anomaly score`) | not intent, not guilt |
| **Exception** | Does the run cross the review rule (`k=3 OR ≥0.97`)? | `RunRule` | not a finding |
| **Suspicion** | Does the evidence warrant an investigation? | admin review | not a verdict |
| **Fraud** | Was it intentional deception for gain? | investigation / HR / legal | not something the model can see |

## Why "fraud" was the wrong noun

Fraud requires intent, deception and a gain. The model sees eight movement
features: speed, acceleration, distance to target, progress, heading change,
bearing error, stall time and progress rate. GPS drift, a tunnel, a dead phone,
traffic, roadworks, a lost courier, a multi-drop route and a spoofer all produce
the same observable anomalies. The model cannot tell them apart, so its output
is a **reason to look**, not a finding.

Using "fraud" in the UI or API also creates a liability: it tells the admin a
verdict before the investigation. The product deliberately leaves the decision
to a human.

## Admin review decisions (feedback labels)

| Decision | Meaning | Training label |
|---|---|---|
| `CONFIRMED` | admin confirms the trajectory anomaly is real | positive |
| `DISMISSED` | admin judges the run honest / false alarm | negative |
| `ESCALATED` | needs further investigation | none (pending) |

Stored in `trajectory_reviews` — one upserted row per delivery — with the
reviewer, timestamp, optional note and a snapshot of the trail on screen. The
model is not retrained on these rows yet; they are the feedback loop's first
step.

**Independent signals** shown in the admin modal (`RAISED` / `CLEAR` / `NEUTRAL` /
`UNAVAILABLE`) are rule-based evidence from the trajectory run rule, route
deviation vs OSRM, proof of delivery, handover code, seal integrity, customer
rating and prior reviews — not a model score. See
[`ai/INTEGRITY_SIGNALS.md`](ai/INTEGRITY_SIGNALS.md).

## Naming map

| Current name | Honest name | Status |
|---|---|---|
| fraud detection model | **trajectory integrity model** | docs/UI |
| fraud score | **movement anomaly score** | docs/UI |
| fraud trail | **movement trail** | docs/UI |
| fraud panel | **delivery integrity review** | docs/UI |
| `fraud` JSON field | **anomaly flag** | legacy, kept for compatibility |
| `fraud` boolean on a fix | **anomalous fix** | legacy |
| `/admin/fraud/predict` | `/admin/trajectory/score` | legacy; rename in Phase 2 |
| `/admin/deliveries/fraud-trail(s)` | `/admin/deliveries/movement-trail(s)` | legacy; Phase 2 |
| `TrajectoryFraudService` | `TrajectoryIntegrityService` | internal; Phase 2 |
| `field_runs.label = TELEPORT…` | anomaly type | legacy; Phase 2 |

**Phase 1 (done):** user-facing labels, docs, glossary. No API, class or
database change.

**Phase 2 (optional):** rename the Java classes, endpoints and DB columns, with
migrations and test updates.

## One-line explanation

> "The model detects trajectory anomalies, not fraud. Fraud is the conclusion an
> admin may reach after reviewing the evidence."

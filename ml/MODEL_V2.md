# Model v2 — road-trained, leak-free (2026-12-13)

> **This supersedes the v1 figures** in `AI_AUDIT_*.md`, `PROJECT_OVERVIEW.md`,
> `DEMO.md` and `ADVANCEMENT_BY_SECTION.md`. Those remain as historical records.

## Naming

This artifact is a **trajectory integrity model**, not a fraud detector. It
scores movement anomalies; an admin decides whether a flagged run is suspicious;
"fraud" is a later, human conclusion. The four levels and the legacy field names
are in [`../docs/GLOSSARY.md`](../docs/GLOSSARY.md). The `fraud` JSON field and the
`/admin/fraud/*` paths are kept for compatibility and will be renamed in Phase 2.

## What changed

| Area | v1 | v2 |
|---|---|---|
| Training data | random-walk simulator | **OSRM road runs**, fraud injected into them |
| Split | fraud rows copied from the reporting holdout | disjoint run-level seed ranges: train / validation / test |
| Forest size | chosen on the reporting holdout | chosen on validation |
| Threshold | 0.82 (on the reporting holdout) | **0.775** (validation, 1% honest-fix budget) |
| Patterns | teleport, sprint, drift | teleport, sprint, drift, parked-far, loop |
| GPS | clean simulator fixes | domain randomisation: 4–10 m noise, 0–7% multipath |

An intermediate v2 attempt trained only on a directed random-walk simulator.
It looked excellent on its own split (0.861 / 0.645) but collapsed on the OSRM
holdout: 0.224 precision and 7.26% of honest fixes flagged. The road holdout
caught it, so training now uses road geometry. **OSRM must be reachable at
`localhost:5000` to train.**

## Artifact

- **120 trees**, depth 12, min samples per leaf 5.
- Threshold **0.775**.
- 1.5 MB gzipped (10.9 MB raw).
- `synthetic=true`; the backend refuses to start without the artifact.

## Internal test split (disjoint road seeds, scored once)

60 honest + 150 fraud runs.

| Broadcast metric | Value |
|---|---:|
| Precision | 0.782 |
| Recall | 0.528 |
| F1 | 0.630 |
| Honest fixes flagged | 1.01% |

| Pattern | Runs flagged |
|---|---:|
| TELEPORT | 26/30 (87%) |
| SPRINT | 28/30 (93%) |
| DRIFT_THEN_VANISH | 28/30 (93%) |
| PARKED_FAR | 30/30 (100%) |
| LOOP | 15/30 (50%) |
| HONEST (false alerts) | 3/60 (5%) |

## External noisy holdout (`evaluate_noisy.py`, 218 OSRM runs, 10 m noise)

This is the independent check: different seeds, heavier noise, not used for
selection.

| Broadcast metric | v1 | v2 |
|---|---:|---:|
| Precision | 0.636 | **0.647** |
| Recall | 0.443 | **0.530** |
| F1 | 0.522 | **0.583** |
| Honest fixes flagged | 1.10% | 1.26% |

95% cluster-bootstrap CI on v2: precision [0.593, 0.701], recall [0.484, 0.579],
F1 [0.543, 0.622].

Fix-level recall per pattern:

| Pattern | v1 | v2 |
|---|---:|---:|
| TELEPORT | 100.0% | 100.0% |
| SPRINT | 79.5% | 73.5% |
| DRIFT_THEN_VANISH | 59.7% | 55.0% |
| LOOP | 0.3% | **33.9%** |

Run level under ANY single flagged fix (not the shipped rule):
fraud 157/158 (99.4%), honest untouched 34/60 (56.7%).

## Shipped run rule (`k=3 OR score ≥ 0.97`)

`measure_or_clause.py`, disjoint tune/test seeds plus 400 fresh honest runs:

| Metric | v1 | v2 |
|---|---:|---:|
| TPR | 71/98 (72.4%) | **80/98 (81.6%)** |
| FPR | 29/400 (7.25%) | 38/400 (9.50%) |
| TELEPORT | 23/25 | 22/25 |
| SPRINT | 23/25 | 21/25 |
| DRIFT_THEN_VANISH | 24/25 | 24/25 |
| LOOP | 1/23 | **13/23** |

The 2% fix budget was rejected: it lifted TPR to 90.8% but flagged **16.25%** of
honest runs. 1% keeps the rule usable.

## Base rate (`base_rate.py`, projection)

At 1% prevalence: **8.0%** precision, about 11.5 false positives per true
positive. At 5%: 31.1%. At 20%: 68.2%. This is algebra, not a field result.

## Honest limits

- The data is **synthetic**: OSRM provides geometry, but honest speed/stop
  behaviour and every fraud pattern still come from our own code.
- Road training and road evaluation share a generator, so the 0.647 / 0.530
  figure is not an independent field test — it is an independent seed set.
- DRIFT_THEN_VANISH localises only ~55% of falsified fixes, though the run rule
  catches 96% of runs. LOOP is now detectable but still the weakest pattern.
- The threshold is a decision boundary, not a calibrated business probability.
- 0 real courier runs are represented in any split.

## Reproduce

```powershell
docker compose up -d postgres osrm        # training needs OSRM on :5000
python ml/train_fraud_model.py
python ml/evaluate_noisy.py
python ml/measure_or_clause.py
python ml/bootstrap_ci.py
python ml/base_rate.py
cd backend
.\mvnw.cmd "-Dtest=TrajectoryFraudModelTest,FraudPredictionServiceTest" test
```

`train_fraud_model.py` writes the model, `ml/training_report.json`, and the
parity fixture to both `ml/` and `backend/src/test/resources/` (the copy Maven
loads). Java↔sklearn is asserted under 1e-6; measured worst difference is
2.2e-16.

## Deploying

The running `delivery_backend` container still has the v1 model baked into its
image. Rebuild it after training:

```powershell
docker compose up -d --build backend
```

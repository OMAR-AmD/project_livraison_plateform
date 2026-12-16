# ml/ — offline training and evaluation

This folder is offline only. The Spring backend loads the exported artifact
once at startup and performs inference in-process; there is no training code in
the backend and no external LLM API.

**Current artifact: v2 (2026-12-13).** See [`MODEL_V2.md`](MODEL_V2.md) for the
protocol and the test numbers. Figures in the older `AI_AUDIT_*` documents are
v1 and are kept only as history.

**Naming:** this model detects **trajectory anomalies**, not fraud. Fraud is the
conclusion an admin may reach after review. See [`../docs/GLOSSARY.md`](../docs/GLOSSARY.md).

**Independent signals:** the admin modal also shows rule-based evidence from
proof of delivery, handover code, seal integrity, customer rating and prior
reviews — see [`../docs/ai/INTEGRITY_SIGNALS.md`](../docs/ai/INTEGRITY_SIGNALS.md).

**Feedback labels:** admin review decisions (`CONFIRMED`, `DISMISSED`,
`ESCALATED`) are stored in the `trajectory_reviews` table and exported with
`scripts/trajectory_reviews_export.sql`. The shipped model is not retrained on
them yet; they are the first half of the loop.

## Environment

```bash
python -m venv .venv
# Windows: .venv\Scripts\activate
# Linux/macOS: source .venv/bin/activate
python -m pip install -r ml/requirements.txt
```

Python 3.11.9, numpy 2.4.6, scikit-learn 1.9.1 (see `requirements.txt`).

## Commands

| Goal | Command (from the repository root) | Output |
|---|---|---|
| Simulate + train + export the shipped RF | `python ml/train_fraud_model.py` | `backend/src/main/resources/model/trajectory_fraud_rf.json(.gz)`, `ml/trajectory_fraud_rf_parity.json` (also copied to test resources) and `ml/training_report.json` |
| Train the Isolation Forest baseline (not shipped) | `python ml/train_trajectory_anomaly.py` | `backend/src/main/resources/model/trajectory_anomaly_iforest.json` + `ml/trajectory_iforest_parity.json` |
| Noisy holdout of the shipped RF | `docker compose up -d osrm` then `python ml/evaluate_noisy.py` | `ml/noisy_eval_report.json` |
| Cluster-bootstrap 95% CIs (runs, not fixes) | `python ml/bootstrap_ci.py` | `ml/bootstrap_ci_report.json` |
| k=3-only diagnostic (excludes the ≥0.97 clause) | `python ml/audit_k3.py` | console report (k=3 baseline; **not** the shipped rule) |
| Shipped run-rule audit (k=3 OR score ≥0.97) | `python ml/measure_or_clause.py` | console report (TPR/FPR on disjoint seeds) |
| Base-rate projection | `python ml/base_rate.py` | `ml/base_rate_report.json` |
| Java↔Python parity test | `cd backend && .\mvnw.cmd -Dtest=TrajectoryFraudModelTest test` (Linux: `./mvnw -Dtest=TrajectoryFraudModelTest test`) | Surefire report; worst float64 difference |

The shipped rule is `RunRule.java` (`k=3 OR score >= 0.97`). `audit_k3.py` is a
k=3-only diagnostic; `measure_or_clause.py` is the shipped-rule audit. On the
v2 road model it reports **80/98 TPR** and **38/400 honest runs flagged**
(9.5%). Quote those, not the v1 counts, once the audits have been rerun.

## Honest limits

The data is synthetic: OSRM supplies the road geometry, but honest driving
behaviour and every fraud pattern still come from our own code. This is pipeline
validation, not field accuracy.

v2 trains on OSRM road runs with a leak-free run-level split (forest size and
threshold chosen on validation; test scored once). On the external noisy holdout
(218 runs, 10 m noise) it scores precision 0.647 / recall 0.530 / F1 0.583, with
1.26% of honest fixes flagged. The shipped rule catches 81.6% of fraud runs and
flags 9.5% of honest runs. The 2% budget was rejected because it flagged 16.25%
of honest runs. See `MODEL_V2.md` for the full comparison.

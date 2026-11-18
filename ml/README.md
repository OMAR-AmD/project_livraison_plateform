# ml/ — offline training and evaluation

This folder is offline only. The Spring backend loads the exported artifact
once at startup and performs inference in-process; there is no training code in
the backend and no external LLM API.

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
| Simulate + train + export the shipped RF | `python ml/train_fraud_model.py` | `backend/src/main/resources/model/trajectory_fraud_rf.json(.gz)` and `ml/trajectory_fraud_rf_parity.json` |
| Train the Isolation Forest baseline (not shipped) | `python ml/train_trajectory_anomaly.py` | `backend/src/main/resources/model/trajectory_anomaly_iforest.json` + `ml/trajectory_iforest_parity.json` |
| Noisy holdout of the shipped RF | `docker compose up -d osrm` then `python ml/evaluate_noisy.py` | `ml/noisy_eval_report.json` |
| Cluster-bootstrap 95% CIs (runs, not fixes) | `python ml/bootstrap_ci.py` | `ml/bootstrap_ci_report.json` |
| k=3-only diagnostic (excludes the ≥0.97 clause) | `python ml/audit_k3.py` | console report (k=3 baseline; **not** the shipped rule) |
| Shipped run-rule audit (k=3 OR score ≥0.97) | `python ml/measure_or_clause.py` | console report (TPR/FPR on disjoint seeds) |
| Base-rate projection | `python ml/base_rate.py` | `ml/base_rate_report.json` |
| Java↔Python parity test | `cd backend && .\mvnw.cmd -Dtest=TrajectoryFraudModelTest test` (Linux: `./mvnw -Dtest=TrajectoryFraudModelTest test`) | Surefire report; worst float64 difference |

The shipped rule is `RunRule.java` (`k=3 OR score >= 0.97`). `audit_k3.py` is a
k=3-only diagnostic; do not quote its 50/98 and 7/400 as the shipped rule.
`measure_or_clause.py` is the shipped-rule audit (71/98 and 29/400).

## Honest limits

The data is synthetic: our simulator generates both honest and fraudulent runs,
so the model learns part of **our definition of fraud**. This is pipeline
validation, not field accuracy. The `loop` pattern is especially weak, and the
teleport pattern is close to a speed rule. The parity test proves that the Java
export is numerically faithful to scikit-learn — it does not prove that the
model is good.

The 0.82 per-fix threshold is selected on the same labelled synthetic set used
for the training report, and the training set includes fraud rows from that set.
Treat the training-holdout 0.780/0.896 figures as **optimistic**. The defensible
number is the noisy holdout with the threshold held fixed: 0.636/0.443. A proper
run-level train/validation/test split is the next step, not a claim we make now.

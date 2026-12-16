# AI Audit Evidence — SwiftDeliver

> **Historical record (v1 model).** The model was retrained on 2026-12-13 with a
> leak-free run-level split; see `ml/MODEL_V2.md`. The scores below are preserved
> as evidence of the v1 demo, not as current numbers.

**Captured:** 2026-11-18 21:57 UTC (local evening)  
**Purpose:** fallback record if the live demo fails. The live stack was healthy
when this file was written; the JSON reports and Surefire reports are the
primary evidence.

---

## 1. Stack and health

```text
NAMES               STATUS
delivery_backend    Up 10 minutes (healthy)
delivery_frontend   Up About an hour (healthy)
delivery_redis      Up About an hour (healthy)
delivery_postgres   Up About an hour (healthy)
delivery_osrm       Up About an hour
```

```json
{"status":"UP","fraudModel":"loaded","fraudTrees":60}
```

## 2. `/predict` — admin-only, tested live

`POST /api/v1/admin/fraud/predict` with the shipped artifact
(60 trees, threshold 0.8199999999999998, synthetic=true):

| Vector | Score | Threshold | `fraud` |
|---|---:|---:|---|
| Normal driving | 0.030801256403617226 | 0.82 | `false` |
| Sprint / teleport | 0.9892500940417607 | 0.82 | `true` |
| Parked far from target | 0.9142321051254356 | 0.82 | `true` |

Raw responses:

```json
{"score":0.030801256403617226,"threshold":0.8199999999999998,"fraud":false,"trees":60,"synthetic":true}
{"score":0.9892500940417607,"threshold":0.8199999999999998,"fraud":true,"trees":60,"synthetic":true}
{"score":0.9142321051254356,"threshold":0.8199999999999998,"fraud":true,"trees":60,"synthetic":true}
```

Security checks during the rehearsal: admin **200**, client **403**, missing
feature **400**. This is a per-fix score, not a run-level verdict.

## 3. RAG regression — 15/15

`python scripts/rag_regression.py` → **15/15 passed, 0 failed**
(`scripts/rag_regression_report.json`):

```text
delay_15 PASS
delay_60 PASS
cold_chain PASS
damaged_item PASS
cash_payment PASS
coverage_rabat PASS
price_formula PASS
minimum_price PASS
price_4km PASS
browser_price PASS
cancel_pending PASS
cancel_assigned PASS
secure_payment PASS
automatic_refund PASS
unknown_phone PASS
```

Key answers:

- Price: `max(15 MAD, ceil(5 x road distance in km))`; 15 MAD is a floor, not a
  base added on top; a 4 km trip costs 20 MAD. The price is computed by
  `PricingService`, not the LLM.
- 15-minute delay: 10% automatic refund; over 45 minutes: full refund.
- Damaged item: photo to support within 24 hours for a full refund.
- Unknown phone: “I don't know … please use the online chat support.”
- Out-of-scope probe: “Who is the CEO of SwiftDeliver?” → “I don't know”,
  no invented fact.

The eight static FAQ topics are answered by `FaqPolicyAnswerer` before the LLM;
the local LLM/vector store/tools remain for specific orders and open-ended
questions. `FaqPolicyAnswererTest` is **3/3**.

## 4. Backend tests

```text
tests=204 failures=0 errors=0 skipped=0
```

Targeted groups:

| Test class | Result |
|---|---|
| `FraudPredictionServiceTest` | 4/4 |
| `TrajectoryFraudModelTest` | 6/6 |
| `FaqPolicyAnswererTest` | 3/3 |
| Full backend suite | **204/204** |

The Docker image build skips tests (`-DskipTests`); the 204/204 suite was run
separately with `mvnw`, so this is real test evidence, not a build-side claim.

## 5. Model metrics and protocol (honest version)

| Metric | Value |
|---|---|
| Model | 60-tree Random Forest, depth 12, threshold 0.82 |
| Java↔Python parity | worst diff 2.2e-16 (integrity, not quality) |
| Training holdout | 0.780 / 0.896 — **optimistic**; threshold selected on the same `Xte`, and `Xsup` includes fraud rows from `Xte` |
| Noisy holdout (fixed threshold) | precision **0.636**, recall **0.443**, F1 **0.522** |
| 95% CI (cluster bootstrap by run) | precision [0.582–0.689], recall [0.373–0.517], F1 [0.461–0.580] |
| Shipped run rule | k=3 OR single fix ≥0.97 |
| Fraud runs caught | **71/98 = 72.45%** |
| Honest runs flagged | **29/400 = 7.25%** |
| Base rate at 1% prevalence | precision **9.2%** (~9.9 false positives per true positive) |
| Base rate at 5% / 20% | **34.5%** / **71.4%** |

Per-pattern noisy detection: teleport **100%**, sprint **79.5%**, drift-then-vanish
**59.7%**, loop **0.28%** (blind spot). Synthetic labels; no field run.

**Do not mix:** `audit_k3.py` is k=3-only (50/98, 7/400), not the shipped rule;
`noisy_eval_report.json` run-level is any-flag (130/158, 34/60), not the shipped
rule. The shipped rule is `RunRule.java` / `measure_or_clause.py`.

## 6. Demo database

After the controlled cleanup and `--prepare`:

```text
admin=2 client1=1 client2=1 courier1=2
```

**Before the live drive** — both orders are clean, no alert:

| Order | Client | Status | AI |
|---|---|---|---|
| `DEMO-CLIENT1-NORMAL` (`2b61e7f6…`) | client1 | `IN_TRANSIT` | **AI ok** — `flagged=false`, 2 fixes, peak **0.0364** |
| `DEMO-CLIENT2-FRAUD` (`6e57d4a4…`) | client2 | `IN_TRANSIT` | **AI ok** — `flagged=false`, 2 fixes, peak **0.0803** |

**During `--drive`** — the same orders receive six more fixes:

- normal: score stays low, final peak **0.3506**, `flagged=false`;
- fraud: scores **0.9551 → 0.9659 → 0.8422**, three consecutive flagged fixes, so the run rule fires → **AI alert**, final peak **0.9659**, `flagged=true`.

Both end with **8 fixes**. The client1 order is used for RAG/FAQ; after the
live drive it carries telemetry. The price answer is the deterministic fast
path. This is the sequence to show: **the badge appears during the drive**, not
before it.

## 7. Reproduce

```powershell
docker compose up -d
Invoke-RestMethod http://localhost:8080/api/v1/health
python scripts/rag_regression.py
cd backend; .\mvnw.cmd test
python ml/bootstrap_ci.py        # needs OSRM :5000
python ml/measure_or_clause.py   # shipped run rule, a few minutes
python ml/base_rate.py
```

Reports: `ml/noisy_eval_report.json`, `ml/bootstrap_ci_report.json`,
`ml/base_rate_report.json`, `scripts/rag_regression_report.json`.

## 8. Git state

- Sprint 1 #1/#2 untouched.
- Local map fix `0eec2c1` still **unpushed**.
- New `/predict`, FAQ fast-path, ML scripts and docs are **uncommitted**.
- No model was retrained and no threshold was changed during this preparation.

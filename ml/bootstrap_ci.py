"""
Cluster-bootstrap confidence intervals for the noisy holdout.

WHY
    evaluate_noisy.py reports aggregate counts. A reviewer will ask whether
    those numbers are stable. This script rebuilds the same noisy holdout
    (same seeds, generators and shipped artifact), scores it, and resamples
    whole runs with replacement. Resampling runs rather than individual fixes
    respects the correlation between fixes from one trajectory.

WHAT IT IS NOT
    It does not retrain, rewrite the artifact, or evaluate the shipped k=3
    run rule. The run-level numbers printed here are the ANY-FLAG baseline
    (the same one as noisy_eval_report.json), not the k=3/0.97 rule. The k=3
    audit is ml/audit_k3.py.

RUN
    python ml/bootstrap_ci.py
"""

import json
import random
from pathlib import Path

import numpy as np

from evaluate_noisy import (
    NOISY_GENERATORS,
    TARGET,
    forest_proba,
    load_model,
    road_normal_gen,
)
from train_trajectory_anomaly import build_dataset

REPO = Path(__file__).resolve().parent.parent
REPORT_PATH = REPO / "ml/bootstrap_ci_report.json"
REFERENCE_PATH = REPO / "ml/noisy_eval_report.json"

DATA_SEED = 20261004
BOOTSTRAP_SEED = 20261118
RESAMPLES = 2000


def safe_div(num, den):
    return float(num) / float(den) if den else 0.0


def broadcast_metrics(y, pred):
    tp = int((pred & y).sum())
    fp = int((pred & ~y).sum())
    fn = int((~pred & y).sum())
    precision = safe_div(tp, tp + fp)
    recall = safe_div(tp, tp + fn)
    f1 = safe_div(2 * precision * recall, precision + recall)
    return precision, recall, f1


def collect_runs():
    random.seed(DATA_SEED)
    np.random.seed(DATA_SEED)
    payload = load_model()
    trees, threshold = payload["trees"], float(payload["threshold"])
    runs = []

    for kind, generator in NOISY_GENERATORS.items():
        for _ in range(40):
            dataset = build_dataset(TARGET, generator)
            if dataset is None:
                continue
            x, y, fraud = dataset
            if len(x) < 4:
                continue
            scores = np.array([forest_proba(trees, row) for row in x])
            runs.append({
                "kind": kind,
                "fraud": bool(fraud),
                "y": np.asarray(y, dtype=bool),
                "pred": scores >= threshold,
            })

    for _ in range(60):
        dataset = build_dataset(TARGET, road_normal_gen)
        if dataset is None:
            continue
        x, y, fraud = dataset
        scores = np.array([forest_proba(trees, row) for row in x])
        runs.append({
            "kind": "normal",
            "fraud": bool(fraud),
            "y": np.asarray(y, dtype=bool),
            "pred": scores >= threshold,
        })

    return runs, threshold, len(trees)


def point_metrics(runs):
    y = np.concatenate([run["y"] for run in runs])
    pred = np.concatenate([run["pred"] for run in runs])
    precision, recall, f1 = broadcast_metrics(y, pred)

    fraud_runs = [run for run in runs if run["fraud"]]
    honest_runs = [run for run in runs if not run["fraud"]]
    fraud_alerted = sum(1 for run in fraud_runs if run["pred"].any())
    honest_untouched = sum(1 for run in honest_runs if not run["pred"].any())

    return {
        "broadcast": {"precision": precision, "recall": recall, "f1": f1},
        "run_any_flag": {
            "fraud_alerted": fraud_alerted,
            "fraud_total": len(fraud_runs),
            "fraud_alert_rate": safe_div(fraud_alerted, len(fraud_runs)),
            "honest_untouched": honest_untouched,
            "honest_total": len(honest_runs),
            "honest_untouched_rate": safe_div(honest_untouched, len(honest_runs)),
        },
    }


def percentile_ci(values):
    if not values:
        return [None, None]
    low, high = np.percentile(np.asarray(values, dtype=float), [2.5, 97.5])
    return [float(low), float(high)]


def cluster_bootstrap(runs):
    rng = np.random.default_rng(BOOTSTRAP_SEED)
    n = len(runs)
    precision, recall, f1 = [], [], []
    fraud_alert, honest_untouched = [], []

    for _ in range(RESAMPLES):
        indices = rng.integers(0, n, n)
        sample = [runs[i] for i in indices]
        y = np.concatenate([run["y"] for run in sample])
        pred = np.concatenate([run["pred"] for run in sample])
        p, r, f = broadcast_metrics(y, pred)
        precision.append(p)
        recall.append(r)
        f1.append(f)

        fraud_runs = [run for run in sample if run["fraud"]]
        honest_runs = [run for run in sample if not run["fraud"]]
        if fraud_runs:
            fraud_alert.append(sum(1 for run in fraud_runs if run["pred"].any()) / len(fraud_runs))
        if honest_runs:
            honest_untouched.append(sum(1 for run in honest_runs if not run["pred"].any()) / len(honest_runs))

    return {
        "broadcast": {
            "precision": percentile_ci(precision),
            "recall": percentile_ci(recall),
            "f1": percentile_ci(f1),
        },
        "run_any_flag": {
            "fraud_alert_rate": percentile_ci(fraud_alert),
            "honest_untouched_rate": percentile_ci(honest_untouched),
        },
        "resamples": RESAMPLES,
        "seed": BOOTSTRAP_SEED,
    }


def main():
    print("=" * 76)
    print("Cluster bootstrap on the noisy holdout (shipped model, no retraining)")
    print("=" * 76)

    runs, threshold, trees = collect_runs()
    print(f"  shipped: {trees} trees, threshold {threshold:.3f}, "
          f"{len(runs)} runs, {sum(len(run['y']) for run in runs)} fixes")

    point = point_metrics(runs)
    ci = cluster_bootstrap(runs)
    p, r, f = point["broadcast"]["precision"], point["broadcast"]["recall"], point["broadcast"]["f1"]
    print(f"\n  broadcast point: precision {p:.3f}  recall {r:.3f}  f1 {f:.3f}")
    print(f"  95% CI (cluster by run, {RESAMPLES} resamples):")
    print(f"    precision [{ci['broadcast']['precision'][0]:.3f}, {ci['broadcast']['precision'][1]:.3f}]")
    print(f"    recall    [{ci['broadcast']['recall'][0]:.3f}, {ci['broadcast']['recall'][1]:.3f}]")
    print(f"    f1        [{ci['broadcast']['f1'][0]:.3f}, {ci['broadcast']['f1'][1]:.3f}]")

    run = point["run_any_flag"]
    run_ci = ci["run_any_flag"]
    print(f"\n  run-level ANY-FLAG (not k=3):")
    print(f"    fraud alerted     {run['fraud_alerted']}/{run['fraud_total']} "
          f"= {run['fraud_alert_rate']:.1%} "
          f"[{run_ci['fraud_alert_rate'][0]:.1%}, {run_ci['fraud_alert_rate'][1]:.1%}]")
    print(f"    honest untouched  {run['honest_untouched']}/{run['honest_total']} "
          f"= {run['honest_untouched_rate']:.1%} "
          f"[{run_ci['honest_untouched_rate'][0]:.1%}, {run_ci['honest_untouched_rate'][1]:.1%}]")

    reference = {}
    if REFERENCE_PATH.exists():
        reference = json.loads(REFERENCE_PATH.read_text(encoding="utf-8")).get("broadcast", {})
        print(f"\n  reference report: precision {reference.get('precision', float('nan')):.3f}  "
              f"recall {reference.get('recall', float('nan')):.3f}  "
              f"f1 {reference.get('f1', float('nan')):.3f}")

    report = {
        "note": ("Cluster bootstrap by run on the noisy holdout. Same data seed and "
                 "shipped artifact as evaluate_noisy.py; synthetic labels, pipeline "
                 "validation, not field performance."),
        "data_seed": DATA_SEED,
        "bootstrap_seed": BOOTSTRAP_SEED,
        "resamples": RESAMPLES,
        "shipped_threshold": threshold,
        "shipped_trees": trees,
        "point": point,
        "ci95": ci,
        "reference_broadcast": reference,
        "run_any_flag_note": ("ANY-FLAG baseline, not the shipped k=3/0.97 rule; "
                              "see ml/audit_k3.py for that rule."),
    }
    REPORT_PATH.write_text(json.dumps(report, indent=1), encoding="utf-8")
    print(f"\n  report: {REPORT_PATH.relative_to(REPO)}")
    print("\ndone.")


if __name__ == "__main__":
    main()

"""
Trajectory fraud model v2 -- offline training with a leak-free run-level split.

WHAT CHANGED FROM v1
    v1 trained on 400 honest runs, then copied the first quarter of the labelled
    holdout's fraud rows into the training set and reported on that same holdout.
    It also picked the forest size and the threshold on the reporting set. Every
    number was therefore optimistic by construction.

    v2 generates three disjoint seed ranges -- train, validation, test -- and
    never lets a run appear in two of them. The forest size is chosen on
    validation, the operating threshold is chosen on validation honest fixes at
    a 2% false-alarm budget, and the test split is touched exactly once, at the
    end. Nothing is refit after that.

WHAT ELSE CHANGED
    * Training runs are generated on real OSRM road geometry. An intermediate
      attempt trained only on a directed simulator: it looked good on its own
      split (0.861 precision / 0.645 recall) but collapsed on the OSRM holdout
      (0.224 precision, 7.26% of honest fixes flagged). The road holdout caught
      it, so training now uses the same road generator. OSRM must be reachable
      at localhost:5000 to train.
    * Fraud is injected into those road runs: teleport, sprint, drift,
      parked-far and loop.
    * Domain randomisation over GPS noise (4-10 m), multipath (0-7%) and
      multipath distance (30-60 m), so the model is not fitted to clean fixes.

HONEST CONSTRAINT
    The data is still synthetic: our simulator defines both the honest traffic
    and the fraud. Test numbers describe this pipeline, not field performance.

RUN
    python ml/train_fraud_model.py
"""

import gzip
import json
import math
import random
from pathlib import Path

import numpy as np
from sklearn.ensemble import RandomForestClassifier
from sklearn.metrics import precision_recall_fscore_support

from evaluate_noisy import (
    NOISY_GENERATORS,
    TARGET,
    road_normal_gen,
    road_or_fallback,
)
from train_trajectory_anomaly import DT_SECONDS, FEATURES, build_dataset

TARGET = (33.5891, -7.6311)

REPO = Path(__file__).resolve().parent.parent
MODEL_PATH = REPO / "backend/src/main/resources/model/trajectory_fraud_rf.json"
PARITY_PATH = REPO / "ml/trajectory_fraud_rf_parity.json"
TEST_PARITY_PATH = REPO / "backend/src/test/resources/trajectory_fraud_rf_parity.json"
REPORT_PATH = REPO / "ml/training_report.json"

# Same noise budget every detector in this project is judged at. The v2 road
# model at 2% flagged ~2.7% of honest fixes on the OSRM holdout, and k=3 then
# amplified that to 16% of honest runs. 1% keeps the run-level rule usable.
FP_BUDGET = 0.01

# Shipped run rule, mirrored in RunRule.java.
K_RULE = 3
HIGH_CONFIDENCE = 0.97

# Disjoint seed ranges. A run cannot appear in two splits because the ranges do
# not overlap, which is the whole point of doing this at run level.
SPLITS = {
    "train": {"honest": 220, "fraud": 70, "seed": 10_000_000},
    "validation": {"honest": 60, "fraud": 30, "seed": 20_000_000},
    "test": {"honest": 60, "fraud": 30, "seed": 30_000_000},
}

# Domain randomisation for every split: the phone is not the clean simulator.
NOISE_SIGMA_M = (4.0, 10.0)
MULTIPATH_PROB = (0.0, 0.07)
MULTIPATH_M = (30.0, 60.0)

# Small grid; each candidate gets the same validation threshold rule.
CANDIDATES = [
    (60, 12, 5),
    (120, 12, 5),
    (120, 14, 3),
    (180, 14, 3),
    (180, 16, 2),
]


def randomized(gen):
    """Add per-run GPS noise on top of whatever the simulator already emits."""
    def wrapped(target_lat, target_lng):
        out = gen(target_lat, target_lng)
        if out is None:
            return None
        pts, d0, bad = out
        sigma = random.uniform(*NOISE_SIGMA_M)
        mp_prob = random.uniform(*MULTIPATH_PROB)
        mp_m = random.uniform(*MULTIPATH_M)
        noisy = []
        for lat, lng, speed, elapsed in pts:
            s = mp_m if random.random() < mp_prob else sigma
            noisy.append((
                lat + random.gauss(0.0, s) / 111_320.0,
                lng + random.gauss(0.0, s)
                / (111_320.0 * math.cos(math.radians(lat))),
                speed,
                elapsed,
            ))
        return noisy, d0, bad
    return wrapped


def road_parked_far_gen(target_lat, target_lng):
    """Park 0.9-3.5 km from the target on a real road run, then claim arrival."""
    base, _ = road_or_fallback(target_lat, target_lng)
    pts, d0, _ = base
    if len(pts) < 12:
        return None
    lat, lng, _, _ = pts[0]
    parked = []
    for _ in range(random.randint(10, 20)):
        parked.append((
            lat + random.gauss(0.0, 3.0) / 111_320.0,
            lng + random.gauss(0.0, 3.0) / (111_320.0 * math.cos(math.radians(lat))),
            random.uniform(0.0, 0.5),
            DT_SECONDS,
        ))
    parked.append((
        target_lat + random.uniform(0.005, 0.02),
        target_lng + random.uniform(-0.02, 0.02),
        0.5,
        DT_SECONDS,
    ))
    return parked, d0, set(range(len(parked)))


FRAUD_GENERATORS = {**NOISY_GENERATORS, "parked_far": road_parked_far_gen}


def collect(gen, count, seed_base, kind):
    """Generate `count` runs, each one a single unit of the split."""
    runs = []
    made = 0
    attempt = 0
    while made < count:
        seed = seed_base + attempt * 7_919
        attempt += 1
        random.seed(seed)
        np.random.seed(seed)
        dataset = build_dataset(TARGET, randomized(gen))
        if dataset is None:
            continue
        x, y, _ = dataset
        if len(x) < 4:
            continue
        runs.append({"x": x, "y": y, "seed": seed, "kind": kind})
        made += 1
        if attempt > count * 40 + 500:
            raise RuntimeError(f"generation stalled for {kind} at seed base {seed_base}")
    return runs


def build_split(name):
    cfg = SPLITS[name]
    honest = collect(road_normal_gen, cfg["honest"], cfg["seed"], "honest")
    fraud = []
    for index, (kind, gen) in enumerate(FRAUD_GENERATORS.items()):
        fraud.extend(collect(gen, cfg["fraud"],
                             cfg["seed"] + 100_000 + index * 10_000, kind))
    return honest, fraud


def stack(runs):
    return (np.vstack([run["x"] for run in runs]),
            np.concatenate([run["y"] for run in runs]))


def score_runs(runs, model):
    scored = []
    for run in runs:
        scored.append({**run, "scores": model.predict_proba(run["x"])[:, 1]})
    return scored


def threshold_at_budget(scores, labels, budget=FP_BUDGET):
    """Loosest threshold that keeps honest fixes below the budget."""
    honest = labels == 0
    total = int(honest.sum())
    grid = np.arange(0.01, 0.999, 0.005)
    for thr in grid:
        flagged = scores >= thr
        fp = int(flagged[honest].sum())
        if total and fp / total < budget:
            return float(thr)
    return float(grid[-1])


def run_flagged(flags, scores, k=K_RULE, high=HIGH_CONFIDENCE):
    streak = 0
    for flag, score in zip(flags, scores):
        streak = streak + 1 if flag else 0
        if streak >= k or score >= high:
            return True
    return False


def evaluate(runs, model, threshold):
    scores = np.concatenate([run["scores"] for run in runs])
    labels = np.concatenate([run["y"] for run in runs])
    flags = scores >= threshold
    precision, recall, f1, _ = precision_recall_fscore_support(
        labels, flags, average="binary", zero_division=0)

    honest = labels == 0
    honest_fix_flag_rate = float(flags[honest].mean()) if honest.any() else 0.0

    per_kind = {}
    for run in runs:
        entry = per_kind.setdefault(run["kind"], {
            "runs": 0, "runs_flagged": 0, "fraud_fixes": 0, "fraud_caught": 0,
        })
        run_flags = run["scores"] >= threshold
        entry["runs"] += 1
        entry["runs_flagged"] += 1 if run_flagged(run_flags, run["scores"]) else 0
        entry["fraud_fixes"] += int(run["y"].sum())
        entry["fraud_caught"] += int(run_flags[run["y"] == 1].sum())

    for entry in per_kind.values():
        entry["run_rate"] = entry["runs_flagged"] / entry["runs"]
        entry["fix_recall"] = (
            entry["fraud_caught"] / entry["fraud_fixes"]
            if entry["fraud_fixes"] else None
        )

    return {
        "broadcast": {
            "tp": int((flags & (labels == 1)).sum()),
            "fn": int((~flags & (labels == 1)).sum()),
            "fp": int((flags & (labels == 0)).sum()),
            "tn": int((~flags & (labels == 0)).sum()),
            "precision": float(precision),
            "recall": float(recall),
            "f1": float(f1),
            "honest_fix_flag_rate": honest_fix_flag_rate,
        },
        "per_kind": per_kind,
    }


def run_level_summary(runs, model, threshold):
    fraud_runs = fraud_flagged = 0
    honest_runs = honest_flagged = 0
    for run in runs:
        scores = model.predict_proba(run["x"])[:, 1]
        flagged = run_flagged(scores >= threshold, scores)
        if run["kind"] == "honest":
            honest_runs += 1
            honest_flagged += 1 if flagged else 0
        else:
            fraud_runs += 1
            fraud_flagged += 1 if flagged else 0
    return {
        "fraud_run_recall": fraud_flagged / fraud_runs if fraud_runs else 0.0,
        "honest_run_fpr": honest_flagged / honest_runs if honest_runs else 0.0,
    }


def flatten(estimator):
    """One tree as a flat node array, in sklearn's own index order."""
    tree = estimator.tree_
    return [{
        "left": int(tree.children_left[i]),
        "right": int(tree.children_right[i]),
        "feature": int(tree.feature[i]),
        "threshold": float(tree.threshold[i]),
        "value": float(tree.value[i][0][1]),
        "isLeaf": bool(tree.children_left[i] == -1),
    } for i in range(tree.node_count)]


def print_block(name, block):
    broadcast = block["broadcast"]
    print(f"  {name:<10} precision {broadcast['precision']:.3f}  "
          f"recall {broadcast['recall']:.3f}  f1 {broadcast['f1']:.3f}  "
          f"honest fixes flagged {broadcast['honest_fix_flag_rate']:.2%}")
    for kind, entry in sorted(block["per_kind"].items()):
        fix = entry["fix_recall"]
        fix_text = f"{fix:.1%}" if fix is not None else "n/a"
        print(f"    {kind:<18} runs {entry['runs_flagged']:>2}/{entry['runs']:<2} "
              f"({entry['run_rate']:.0%})   fixes {fix_text}")


def main():
    print("=" * 78)
    print("Courier trajectory fraud model v2 -- run-level split")
    print("=" * 78)
    print("Training data is SYNTHETIC. Test numbers are pipeline validation,")
    print("not field performance. Nothing is refit after the test split is scored.\n")

    print("generating train / validation / test...")
    splits = {}
    for name in SPLITS:
        honest, fraud = build_split(name)
        splits[name] = honest + fraud
        print(f"  {name:<10} {len(honest):>3} honest, {len(fraud):>3} fraud runs")

    train_runs = splits["train"]
    val_runs = splits["validation"]
    test_runs = splits["test"]

    train_X, train_y = stack(train_runs)
    val_X, val_y = stack(val_runs)
    print(f"\n  training rows: {train_X.shape[0]} "
          f"({int(train_y.sum())} dishonest)")

    print("\nchoosing forest size on validation...")
    candidate_rows = []
    fitted = []
    for n_trees, depth, leaf in CANDIDATES:
        model = RandomForestClassifier(
            n_estimators=n_trees,
            max_depth=depth,
            min_samples_leaf=leaf,
            class_weight="balanced",
            n_jobs=-1,
            random_state=20261213,
        ).fit(train_X, train_y)

        val_scores = model.predict_proba(val_X)[:, 1]
        threshold = threshold_at_budget(val_scores, val_y)
        val_flags = val_scores >= threshold
        p, r, f1, _ = precision_recall_fscore_support(
            val_y, val_flags, average="binary", zero_division=0)
        run_level = run_level_summary(val_runs, model, threshold)

        row = {
            "trees": n_trees, "depth": depth, "leaf": leaf,
            "threshold": threshold,
            "precision": float(p), "recall": float(r), "f1": float(f1),
            **run_level,
        }
        candidate_rows.append(row)
        fitted.append((row, model))
        print(f"  {n_trees:>3} trees depth {depth:<2} leaf {leaf}: "
              f"threshold {threshold:.3f}  precision {p:.3f}  recall {r:.3f}  "
              f"run recall {run_level['fraud_run_recall']:.3f}  "
              f"honest run FPR {run_level['honest_run_fpr']:.1%}")

    # A bigger forest only wins if it buys more than one point of run recall.
    # Artifact size and honest false alerts are real costs, and the v1 mistake
    # was picking the biggest model on a noisy metric.
    eligible = [(row, model) for row, model in fitted if row["honest_run_fpr"] <= 0.06]
    if not eligible:
        eligible = fitted
    best_run_recall = max(row["fraud_run_recall"] for row, _ in eligible)
    shortlist = [(row, model) for row, model in eligible
                 if row["fraud_run_recall"] >= best_run_recall - 0.01]
    chosen, model = min(shortlist, key=lambda pair: pair[0]["trees"])
    threshold = chosen["threshold"]
    print(f"  chosen: {chosen['trees']} trees, depth {chosen['depth']}, "
          f"leaf {chosen['leaf']}, threshold {threshold:.3f}")

    print("\nvalidation (used for selection, not a result):")
    val_block = evaluate(score_runs(val_runs, model), model, threshold)
    print_block("validation", val_block)

    print("\ntest (scored once):")
    test_block = evaluate(score_runs(test_runs, model), model, threshold)
    print_block("test", test_block)

    print("\nfeature importance:")
    for index in np.argsort(-model.feature_importances_):
        print(f"  {FEATURES[index]:<22} {model.feature_importances_[index] * 100:5.1f}%")

    print("\nwriting model...")
    payload = {
        "format": "swiftdeliver-trajectory-fraud-rf/1",
        "trainedAt": "2026-12-13",
        "features": FEATURES,
        "threshold": threshold,
        "trainingBroadcasts": int(train_X.shape[0]),
        "synthetic": True,
        "note": ("v2: leak-free run-level split, honest simulator drives toward "
                 "the target, loop is in the training distribution, GPS domain "
                 "randomisation. Synthetic labels: pipeline validation, not field "
                 "performance."),
        "trees": [flatten(estimator) for estimator in model.estimators_],
    }
    MODEL_PATH.parent.mkdir(parents=True, exist_ok=True)
    MODEL_PATH.write_text(json.dumps(payload), encoding="utf-8")
    with gzip.open(str(MODEL_PATH) + ".gz", "wt", encoding="utf-8") as handle:
        handle.write(json.dumps(payload))
    print(f"  {MODEL_PATH.relative_to(REPO)}  "
          f"({MODEL_PATH.stat().st_size / 1024:.0f} KB raw, "
          f"{MODEL_PATH.with_suffix('.json.gz').stat().st_size / 1024:.0f} KB gzipped, "
          f"{len(payload['trees'])} trees)")

    # Parity fixture: sklearn's own probability, so the Java evaluator is proved
    # to agree rather than assumed to.
    test_X, _ = stack(test_runs)
    all_scores = model.predict_proba(test_X)[:, 1]
    indexes = np.random.RandomState(7).choice(test_X.shape[0], 200, replace=False)
    fixture = json.dumps({
        "note": "predict_proba from sklearn; Java TrajectoryFraudModel must match within 1e-6",
        "vectors": [[float(v) for v in test_X[i]] for i in indexes],
        "scores": [float(all_scores[i]) for i in indexes],
    }, indent=1)
    # Two copies on purpose: the ML folder keeps the artefact next to the
    # training code, and the test resources copy is what Maven actually loads.
    PARITY_PATH.write_text(fixture, encoding="utf-8")
    TEST_PARITY_PATH.parent.mkdir(parents=True, exist_ok=True)
    TEST_PARITY_PATH.write_text(fixture, encoding="utf-8")
    print(f"  {PARITY_PATH.relative_to(REPO)}  (200 vectors)")
    print(f"  {TEST_PARITY_PATH.relative_to(REPO)}  (same fixture)")

    REPORT_PATH.write_text(json.dumps({
        "format": "swiftdeliver-training-report/2",
        "protocol": ("disjoint run-level seed ranges; forest size and threshold "
                     "chosen on validation; test scored once"),
        "splits": {name: {"runs": len(runs),
                          "honest": sum(1 for r in runs if r["kind"] == "honest"),
                          "fraud": sum(1 for r in runs if r["kind"] != "honest")}
                   for name, runs in splits.items()},
        "domain_randomisation": {
            "noise_sigma_m": NOISE_SIGMA_M,
            "multipath_prob": MULTIPATH_PROB,
            "multipath_m": MULTIPATH_M,
        },
        "candidates": candidate_rows,
        "chosen": chosen,
        "validation": val_block,
        "test": test_block,
        "feature_importance": dict(zip(FEATURES, [float(v) for v in model.feature_importances_])),
        "caveats": [
            "SYNTHETIC: the simulator defines both honest traffic and fraud.",
            "Test numbers are pipeline validation, not field performance.",
            "No real courier run is represented in any split.",
            "Domain randomisation narrows the noisy-holdout gap but does not remove it.",
        ],
    }, indent=2), encoding="utf-8")
    print(f"  {REPORT_PATH.relative_to(REPO)}")

    print("\ndone.")


if __name__ == "__main__":
    main()

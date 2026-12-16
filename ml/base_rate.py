"""
Base-rate projection for the SHIPPED run rule.

The shipped rule is RunRule.java:
    flagged = k=3 consecutive flagged fixes OR one fix with score >= 0.97

Inputs are read from ml/run_rule_report.json, written by ml/measure_or_clause.py.
If that report is absent, the v1 constants are used as a fallback and the
warning says so.

Do NOT use audit_k3.py's k=3-only numbers: that script deliberately excludes
the OR clause and therefore does not describe the rule the backend actually runs.

The projection is algebraic, not a new empirical result:
    precision(pi) = pi * TPR / (pi * TPR + (1 - pi) * FPR)

RUN
    python ml/measure_or_clause.py   # writes the counts
    python ml/base_rate.py
"""

import json
from pathlib import Path

RULE_PATH = Path(__file__).resolve().parent / "run_rule_report.json"
PREVALENCES = (0.01, 0.05, 0.20)
REPORT_PATH = Path(__file__).resolve().parent.parent / "ml/base_rate_report.json"


def load_counts():
    if RULE_PATH.exists():
        data = json.loads(RULE_PATH.read_text(encoding="utf-8"))
        return (float(data["tpr"]), float(data["fpr"]),
                data["tpr_counts"], data["fpr_counts"], True)
    # v1 fallback: only so this script still runs before the audit is redone.
    return 71 / 98, 29 / 400, "71/98", "29/400", False


def precision_at(prevalence, tpr, fpr):
    numerator = prevalence * tpr
    denominator = numerator + (1 - prevalence) * fpr
    return numerator / denominator if denominator else 0.0


def main():
    tpr, fpr, tpr_counts, fpr_counts, fresh = load_counts()
    print("=" * 76)
    print("Base-rate projection -- shipped rule: k=3 OR score >= 0.97")
    print("=" * 76)
    if fresh:
        print("  source: ml/run_rule_report.json")
    else:
        print("  WARNING: ml/run_rule_report.json missing; using v1 constants.")
    print(f"  TPR = {tpr_counts} = {tpr:.2%}   FPR = {fpr_counts} = {fpr:.2%}")
    print("  projection: precision = pi*TPR / (pi*TPR + (1-pi)*FPR)")
    print()
    print("  prevalence | precision | false positives per true positive")
    print("  -----------+-----------+----------------------------------")

    rows = []
    for prevalence in PREVALENCES:
        precision = precision_at(prevalence, tpr, fpr)
        false_per_true = (1 - precision) / precision if precision else float("inf")
        rows.append({
            "prevalence": prevalence,
            "precision": precision,
            "false_positives_per_true_positive": false_per_true,
        })
        print(f"  {prevalence:>9.0%} | {precision:>8.1%} | {false_per_true:>8.2f}")

    print(f"\n  At 1% prevalence, about "
          f"{rows[0]['false_positives_per_true_positive'] + 1:.0f} alerts are "
          f"raised per true positive; this is a projection, not a field measurement.")

    report = {
        "note": ("Algebraic base-rate projection for the shipped k=3 OR >=0.97 rule. "
                 "Synthetic, disjoint seed sets; not field performance."),
        "rule": "k=3 consecutive flagged fixes OR single score >= 0.97",
        "source_report": str(RULE_PATH.name),
        "tpr": tpr,
        "fpr": fpr,
        "tpr_counts": tpr_counts,
        "fpr_counts": fpr_counts,
        "rows": rows,
    }
    REPORT_PATH.write_text(json.dumps(report, indent=1), encoding="utf-8")
    print(f"\n  report: {REPORT_PATH.relative_to(REPORT_PATH.parent.parent)}")
    print("\ndone.")


if __name__ == "__main__":
    main()

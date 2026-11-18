"""
Base-rate projection for the SHIPPED run rule.

The shipped rule is RunRule.java:
    flagged = k=3 consecutive flagged fixes OR one fix with score >= 0.97

Inputs measured by ml/measure_or_clause.py on disjoint seed sets:
    TPR = 71/98  = 72.4%  (fraud runs caught)
    FPR = 29/400 = 7.25%  (honest runs flagged)

Do NOT use audit_k3.py's k=3-only numbers (50/98 and 7/400) here: that script
deliberately excludes the OR clause and therefore does not describe the rule
the backend actually runs.

The projection is algebraic, not a new empirical result:
    precision(pi) = pi * TPR / (pi * TPR + (1 - pi) * FPR)

RUN
    python ml/base_rate.py
"""

import json
from pathlib import Path

TPR = 71 / 98
FPR = 29 / 400
PREVALENCES = (0.01, 0.05, 0.20)
REPORT_PATH = Path(__file__).resolve().parent.parent / "ml/base_rate_report.json"


def precision_at(prevalence):
    numerator = prevalence * TPR
    denominator = numerator + (1 - prevalence) * FPR
    return numerator / denominator if denominator else 0.0


def main():
    print("=" * 76)
    print("Base-rate projection -- shipped rule: k=3 OR score >= 0.97")
    print("=" * 76)
    print(f"  TPR = 71/98 = {TPR:.2%}   FPR = 29/400 = {FPR:.2%}")
    print("  projection: precision = pi*TPR / (pi*TPR + (1-pi)*FPR)")
    print()
    print("  prevalence | precision | false positives per true positive")
    print("  -----------+-----------+----------------------------------")

    rows = []
    for prevalence in PREVALENCES:
        precision = precision_at(prevalence)
        false_per_true = (1 - precision) / precision if precision else float("inf")
        rows.append({
            "prevalence": prevalence,
            "precision": precision,
            "false_positives_per_true_positive": false_per_true,
        })
        print(f"  {prevalence:>9.0%} | {precision:>8.1%} | {false_per_true:>8.2f}")

    print("\n  Interpretation: at 1% prevalence, about 9 in 10 alerts are")
    print("  false alarms; at 20%, the review budget is much more favourable.")
    print("  This is a projection, not a field measurement.")

    report = {
        "note": ("Algebraic base-rate projection for the shipped k=3 OR >=0.97 rule. "
                 "Synthetic, disjoint seed sets; not field performance."),
        "rule": "k=3 consecutive flagged fixes OR single score >= 0.97",
        "tpr": TPR,
        "fpr": FPR,
        "tpr_counts": "71/98",
        "fpr_counts": "29/400",
        "rows": rows,
    }
    REPORT_PATH.write_text(json.dumps(report, indent=1), encoding="utf-8")
    print(f"\n  report: {REPORT_PATH.relative_to(REPORT_PATH.parent.parent)}")
    print("\ndone.")


if __name__ == "__main__":
    main()

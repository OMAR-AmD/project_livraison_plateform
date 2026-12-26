#!/usr/bin/env python3
"""
Dependency-free health watchdog + optional webhook alert.

Designed for a cron / Windows Task Scheduler / GitHub Action fallback when no
Prometheus stack is running. Checks:
  * public API health: GET {base}/health -> status UP and fraudModel loaded
  * management health (if --management-url given): GET /actuator/health -> UP

Exit code 0 when healthy, 1 otherwise. When --webhook (or ALERT_WEBHOOK_URL)
is set, a Slack-compatible {"text": "..."} payload is POSTed on failure.

Example:
    python scripts/health_alert.py \
      --base-url http://localhost:8080/api/v1 \
      --management-url http://localhost:9090/actuator/health \
      --webhook https://hooks.slack.com/services/XXX/YYY/ZZZ
"""
import argparse
import json
import os
import sys
import urllib.error
import urllib.request
from datetime import datetime, timezone


def fetch_json(url, timeout=5.0):
    with urllib.request.urlopen(url, timeout=timeout) as res:
        return json.loads(res.read().decode("utf-8"))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--base-url", default=os.environ.get("DELIVERY_API", "http://localhost:8080/api/v1"))
    parser.add_argument("--management-url", default=os.environ.get("MANAGEMENT_HEALTH_URL", ""))
    parser.add_argument("--webhook", default=os.environ.get("ALERT_WEBHOOK_URL", ""))
    parser.add_argument("--timeout", type=float, default=5.0)
    args = parser.parse_args()

    problems = []
    try:
        health = fetch_json(args.base_url.rstrip("/") + "/health", args.timeout)
        if health.get("status") != "UP":
            problems.append(f"API status={health.get('status')}")
        if health.get("fraudModel") != "loaded":
            problems.append(f"model={health.get('fraudModel')}")
        if not isinstance(health.get("fraudTrees"), int) or health["fraudTrees"] <= 0:
            problems.append("model has no trees")
    except Exception as e:
        problems.append(f"API health unreachable: {type(e).__name__}: {e}")

    if args.management_url:
        try:
            mgmt = fetch_json(args.management_url, args.timeout)
            if mgmt.get("status") != "UP":
                problems.append(f"management status={mgmt.get('status')}")
        except Exception as e:
            problems.append(f"management health unreachable: {type(e).__name__}: {e}")

    if not problems:
        print("OK: backend healthy")
        return 0

    stamp = datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
    message = f"[SwiftDeliver][{stamp}] ALERT: " + "; ".join(problems)
    print(message, file=sys.stderr)
    if args.webhook:
        try:
            req = urllib.request.Request(
                args.webhook,
                data=json.dumps({"text": message}).encode("utf-8"),
                method="POST",
                headers={"Content-Type": "application/json"},
            )
            with urllib.request.urlopen(req, timeout=args.timeout) as res:
                res.read()
        except Exception as e:
            print(f"webhook failed: {type(e).__name__}: {e}", file=sys.stderr)
    return 1


if __name__ == "__main__":
    sys.exit(main())

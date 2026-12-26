#!/usr/bin/env python3
"""
Small, dependency-free load probe for the delivery platform.

Hits a realistic read mix against a running stack:
  * GET /health                      (unauthenticated liveness)
  * GET /admin/deliveries            (JWT + Postgres)
  * GET /admin/deliveries/fraud-trails (JWT + Redis)

It measures end-to-end latency from the client (urllib opens a fresh
connection per call, so keep-alive gains are NOT included — the numbers are
conservative). Use it to compare a laptop, the free tier and a VPS, not as a
certified benchmark.

Example:
    python scripts/load_test.py --threads 8 --duration 10 \
        --out docs/operations/load-test-local.json
"""
import argparse
import json
import os
import random
import threading
import time
import urllib.error
import urllib.request
from collections import defaultdict

ENDPOINTS = [
    ("GET /health", "/health", False),
    ("GET /admin/deliveries", "/admin/deliveries", True),
    ("GET /admin/deliveries/fraud-trails", "/admin/deliveries/fraud-trails", True),
]


def percentile(sorted_values, pct):
    if not sorted_values:
        return 0.0
    k = max(0, min(len(sorted_values) - 1, int(round((pct / 100.0) * (len(sorted_values) - 1)))))
    return sorted_values[k]


def request_once(url, token=None, timeout=10.0):
    req = urllib.request.Request(url)
    if token:
        req.add_header("Authorization", "Bearer " + token)
    start = time.perf_counter()
    try:
        with urllib.request.urlopen(req, timeout=timeout) as res:
            res.read()
            ok = 200 <= res.status < 300
            status = res.status
    except urllib.error.HTTPError as e:
        ok = False
        status = e.code
    except Exception:
        ok = False
        status = 0
    return (time.perf_counter() - start) * 1000.0, ok, status


def login(base, email, password):
    data = json.dumps({"email": email, "password": password}).encode("utf-8")
    req = urllib.request.Request(base + "/auth/login", data=data, method="POST")
    req.add_header("Content-Type", "application/json")
    with urllib.request.urlopen(req, timeout=10) as res:
        return json.loads(res.read().decode("utf-8"))["token"]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--base-url", default=os.environ.get("DELIVERY_API", "http://localhost:8080/api/v1"))
    parser.add_argument("--email", default=os.environ.get("ADMIN_EMAIL", "admin@swift.com"))
    parser.add_argument("--password", default=os.environ.get("ADMIN_PASSWORD", "password123"))
    parser.add_argument("--threads", type=int, default=8)
    parser.add_argument("--duration", type=float, default=10.0)
    parser.add_argument("--out", default=None)
    args = parser.parse_args()

    base = args.base_url.rstrip("/")
    token = login(base, args.email, args.password)

    latencies = defaultdict(list)
    errors = defaultdict(int)
    statuses = defaultdict(int)
    lock = threading.Lock()
    stop_at = time.perf_counter() + args.duration
    barrier = threading.Barrier(args.threads)

    def worker(seed):
        rng = random.Random(seed)
        barrier.wait()
        while time.perf_counter() < stop_at:
            # Weighted read mix: mostly the cheap admin list + health, some Redis.
            name, path, needs_auth = rng.choices(ENDPOINTS, weights=[3, 4, 2], k=1)[0]
            ms, ok, status = request_once(base + path, token if needs_auth else None)
            with lock:
                latencies[name].append(ms)
                statuses[status] += 1
                if not ok:
                    errors[name] += 1

    started = time.perf_counter()
    threads = [threading.Thread(target=worker, args=(i,), daemon=True) for i in range(args.threads)]
    for t in threads:
        t.start()
    for t in threads:
        t.join()
    elapsed = time.perf_counter() - started

    total = sum(len(v) for v in latencies.values())
    total_errors = sum(errors.values())
    report = {
        "baseUrl": base,
        "threads": args.threads,
        "durationSeconds": round(elapsed, 2),
        "totalRequests": total,
        "requestsPerSecond": round(total / elapsed, 1) if elapsed > 0 else 0,
        "errors": total_errors,
        "statuses": dict(sorted(statuses.items())),
        "endpoints": {},
    }
    print(f"\nLoad probe — {args.threads} threads for {elapsed:.1f}s, "
          f"{total} requests, {report['requestsPerSecond']} req/s, {total_errors} errors")
    for name, values in latencies.items():
        values.sort()
        entry = {
            "requests": len(values),
            "errors": errors[name],
            "p50Ms": round(percentile(values, 50), 1),
            "p95Ms": round(percentile(values, 95), 1),
            "p99Ms": round(percentile(values, 99), 1),
            "meanMs": round(sum(values) / len(values), 1),
        }
        report["endpoints"][name] = entry
        print(f"  {name:<38} n={entry['requests']:>4}  p50={entry['p50Ms']:>6}ms  "
              f"p95={entry['p95Ms']:>6}ms  p99={entry['p99Ms']:>6}ms  errors={entry['errors']}")

    if args.out:
        out_path = os.path.abspath(args.out)
        with open(out_path, "w", encoding="utf-8") as fh:
            json.dump(report, fh, indent=2)
        print(f"  report -> {out_path}")


if __name__ == "__main__":
    main()

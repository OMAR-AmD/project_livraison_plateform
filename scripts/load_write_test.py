#!/usr/bin/env python3
"""
Write-path load probe for the GPS time-series store (InfluxDB 2.x).

Writes line-protocol points (same shape as GpsTimeSeriesStore) into a
dedicated measurement `gps_fix_loadtest` so the real `gps_fix` data is never
touched, measures per-write latency and throughput, then the caller can clean
the measurement with:

    docker exec delivery_influxdb influx delete --org swiftdeliver --bucket gps \
      --token swiftdeliver-influx-token-demo --start 1970-01-01T00:00:00Z \
      --stop 2100-01-01T00:00:00Z --predicate '_measurement="gps_fix_loadtest"'

Example:
    python scripts/load_write_test.py --threads 8 --per-thread 50 \
        --out docs/operations/load-write-local.json
"""
import argparse
import json
import random
import threading
import time
import urllib.error
import urllib.request
import uuid


def percentile(sorted_values, pct):
    if not sorted_values:
        return 0.0
    k = max(0, min(len(sorted_values) - 1, int(round((pct / 100.0) * (len(sorted_values) - 1)))))
    return sorted_values[k]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--influx-url", default="http://localhost:8086")
    parser.add_argument("--org", default="swiftdeliver")
    parser.add_argument("--bucket", default="gps")
    parser.add_argument("--token", default="swiftdeliver-influx-token-demo")
    parser.add_argument("--threads", type=int, default=8)
    parser.add_argument("--per-thread", type=int, default=50)
    parser.add_argument("--out", default=None)
    args = parser.parse_args()

    url = f"{args.influx_url.rstrip('/')}/api/v2/write?org={args.org}&bucket={args.bucket}&precision=ms"
    delivery = str(uuid.uuid4())
    latencies = []
    errors = []
    lock = threading.Lock()
    barrier = threading.Barrier(args.threads)

    def worker(seed):
        rng = random.Random(seed)
        barrier.wait()
        for i in range(args.per_thread):
            lat = 33.57 + rng.uniform(-0.01, 0.01)
            lng = -7.60 + rng.uniform(-0.01, 0.01)
            line = (f"gps_fix_loadtest,delivery_id={delivery},courier_id=loadtest,source=LOADTEST "
                    f"lat={lat:.6f},lng={lng:.6f},speed_mps=8.000,score=0.1000,flagged=0i "
                    f"{int(time.time() * 1000)}")
            req = urllib.request.Request(url, data=line.encode(), method="POST")
            req.add_header("Content-Type", "text/plain")
            req.add_header("Authorization", "Token " + args.token)
            start = time.perf_counter()
            try:
                with urllib.request.urlopen(req, timeout=10) as res:
                    res.read()
                    ok = 204 <= res.status < 300
                    status = res.status
            except urllib.error.HTTPError as e:
                ok = False
                status = e.code
            except Exception as e:
                ok = False
                status = 0
                with lock:
                    errors.append(f"{type(e).__name__}:{status}")
            elapsed_ms = (time.perf_counter() - start) * 1000.0
            with lock:
                latencies.append(elapsed_ms)
                if not ok and status not in (0,):
                    errors.append(f"HTTP {status}")

    started = time.perf_counter()
    threads = [threading.Thread(target=worker, args=(i,), daemon=True) for i in range(args.threads)]
    for t in threads:
        t.start()
    for t in threads:
        t.join()
    elapsed = time.perf_counter() - started

    latencies.sort()
    total = len(latencies)
    report = {
        "target": "InfluxDB /api/v2/write (measurement gps_fix_loadtest)",
        "threads": args.threads,
        "pointsWritten": total,
        "durationSeconds": round(elapsed, 2),
        "pointsPerSecond": round(total / elapsed, 1) if elapsed > 0 else 0,
        "errors": len(errors),
        "p50Ms": round(percentile(latencies, 50), 2),
        "p95Ms": round(percentile(latencies, 95), 2),
        "p99Ms": round(percentile(latencies, 99), 2),
        "meanMs": round(sum(latencies) / total, 2) if total else 0,
    }
    print(f"InfluxDB write probe — {args.threads} threads x {args.per_thread} points: "
          f"{total} points in {elapsed:.2f}s ({report['pointsPerSecond']} pts/s), "
          f"p50={report['p50Ms']}ms p95={report['p95Ms']}ms p99={report['p99Ms']}ms, errors={report['errors']}")
    if args.out:
        import os
        with open(os.path.abspath(args.out), "w", encoding="utf-8") as fh:
            json.dump(report, fh, indent=2)


if __name__ == "__main__":
    main()

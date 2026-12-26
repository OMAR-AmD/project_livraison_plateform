#!/usr/bin/env python3
"""
Anchor the seal chain head outside the database.

The chain itself lives in Postgres. Someone with full database access could in
theory rewrite the whole chain coherently; this script fetches the compact head
(headHash, lastSeq, counts) from the running platform and appends it to a file
in the repository, so the CI run commits that head outside the database.

Guards against a silently rewritten history:
  * the sequence must never go backwards (chain shrank / reverted);
  * at the same sequence the head hash must not change (coherent rewrite);
  * if the chain verifies ok=false the script exits non-zero and writes nothing.

Run:
    python scripts/anchor_chain.py --base-url http://localhost:8080/api/v1 \
        --email admin@swift.com --password password123
"""
import argparse
import json
import os
import sys
import urllib.error
import urllib.request
from datetime import datetime, timezone
from pathlib import Path

REPO = Path(__file__).resolve().parent.parent
DEFAULT_FILE = REPO / "docs" / "architecture" / "chain-anchors.jsonl"


def post_json(url, body, token=None):
    data = json.dumps(body).encode("utf-8")
    req = urllib.request.Request(url, data=data, method="POST")
    req.add_header("Content-Type", "application/json")
    if token:
        req.add_header("Authorization", "Bearer " + token)
    with urllib.request.urlopen(req, timeout=15) as res:
        return json.loads(res.read().decode("utf-8"))


def get_json(url, token):
    req = urllib.request.Request(url)
    req.add_header("Authorization", "Bearer " + token)
    with urllib.request.urlopen(req, timeout=15) as res:
        return json.loads(res.read().decode("utf-8"))


def last_anchor(path: Path):
    if not path.exists():
        return None
    last = None
    for line in path.read_text(encoding="utf-8").splitlines():
        line = line.strip()
        if line:
            last = json.loads(line)
    return last


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--base-url", default=os.environ.get("DELIVERY_API", "http://localhost:8080/api/v1"))
    parser.add_argument("--email", default=os.environ.get("ADMIN_EMAIL", "admin@swift.com"))
    parser.add_argument("--password", default=os.environ.get("ADMIN_PASSWORD", "password123"))
    parser.add_argument("--file", default=str(DEFAULT_FILE))
    args = parser.parse_args()

    base = args.base_url.rstrip("/")
    auth = post_json(f"{base}/auth/login", {"email": args.email, "password": args.password})
    token = auth["token"]
    anchor = get_json(f"{base}/admin/deliveries/proof-chain/anchor", token)

    if not anchor.get("ok"):
        print(f"REFUSING to anchor: chain verification failed "
              f"(brokenAt={anchor.get('brokenAt')}, reason={anchor.get('reason')})", file=sys.stderr)
        return 2

    path = Path(args.file)
    path.parent.mkdir(parents=True, exist_ok=True)
    previous = last_anchor(path)
    new_seq = int(anchor.get("lastSeq") or 0)
    new_hash = anchor.get("headHash") or ""

    if previous is not None:
        prev_seq = int(previous.get("lastSeq") or 0)
        prev_hash = previous.get("headHash") or ""
        if new_seq < prev_seq:
            print(f"TAMPER SUSPECTED: chain sequence went backwards ({prev_seq} -> {new_seq})", file=sys.stderr)
            return 3
        if new_seq == prev_seq and new_hash != prev_hash:
            print("TAMPER SUSPECTED: same sequence, different head hash -> chain was rewritten", file=sys.stderr)
            return 3
        if new_seq == prev_seq and new_hash == prev_hash:
            print(f"chain unchanged at seq {new_seq} ({new_hash[:12]}...); no new anchor written")
            return 0

    record = {
        "anchoredAt": datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
        "lastSeq": new_seq,
        "headHash": new_hash,
        "sealed": int(anchor.get("sealed") or 0),
        "tombstones": int(anchor.get("tombstones") or 0),
        "ok": True,
    }
    with path.open("a", encoding="utf-8") as fh:
        fh.write(json.dumps(record, separators=(",", ":")) + "\n")
    print(f"anchored chain head seq={new_seq} hash={new_hash[:12]}... -> {path}")
    return 0


if __name__ == "__main__":
    sys.exit(main())

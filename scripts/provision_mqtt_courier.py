#!/usr/bin/env python3
"""
Provision a per-courier MQTT identity on the local Mosquitto broker.

The topic identity is the courier UUID: the broker authenticates username =
{courierId} and the ACL pattern only lets that user write under
swiftdeliver/v1/couriers/{courierId}/deliveries/+/position. This script adds
(or updates) the user in the broker's password file and restarts Mosquitto so
the new identity is loaded.

Examples:
    python scripts/provision_mqtt_courier.py --all
    python scripts/provision_mqtt_courier.py --courier-id <uuid>

Password comes from --password or MQTT_COURIER_PASSWORD (default local demo
password `swiftdeliver-mqtt-demo`; override it for anything shared).
"""
import argparse
import os
import subprocess
import sys
from pathlib import Path

REPO = Path(__file__).resolve().parent.parent
DEFAULT_PASSWORD = os.environ.get("MQTT_COURIER_PASSWORD", "swiftdeliver-mqtt-demo")
PASSWD_PATH_IN_CONTAINER = "/mosquitto/config/auth/passwd"


def courier_ids_from_db():
    out = subprocess.run(
        ["docker", "exec", "delivery_postgres", "psql", "-U", "admin", "-d", "delivery_db",
         "-tAc", "select id from users where role = 'LIVREUR' order by email"],
        capture_output=True, text=True, encoding="utf-8",
    )
    if out.returncode != 0:
        raise SystemExit("could not query couriers from Postgres: " + out.stderr.strip())
    return [line.strip() for line in out.stdout.splitlines() if line.strip()]


def provision(courier_id, password, container):
    r = subprocess.run(
        ["docker", "exec", container, "mosquitto_passwd", "-b", PASSWD_PATH_IN_CONTAINER,
         courier_id, password],
        capture_output=True, text=True, encoding="utf-8",
    )
    if r.returncode != 0:
        raise SystemExit(f"mosquitto_passwd failed for {courier_id}: {r.stderr.strip()}")
    print(f"  identity provisioned: {courier_id}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    group = parser.add_mutually_exclusive_group(required=True)
    group.add_argument("--courier-id", help="courier UUID (MQTT username)")
    group.add_argument("--all", action="store_true", help="provision every courier account in Postgres")
    parser.add_argument("--password", default=DEFAULT_PASSWORD)
    parser.add_argument("--container", default="delivery_mosquitto")
    parser.add_argument("--no-restart", action="store_true")
    args = parser.parse_args()

    ids = courier_ids_from_db() if args.all else [args.courier_id]
    if not ids:
        print("no courier ids to provision", file=sys.stderr)
        return 1
    for cid in ids:
        provision(cid, args.password, args.container)
    if not args.no_restart:
        r = subprocess.run(["docker", "compose", "restart", "mosquitto"], cwd=str(REPO),
                           capture_output=True, text=True)
        print("mosquitto restarted" if r.returncode == 0 else "mosquitto restart failed: " + r.stderr.strip())
    print("Each courier can now publish only under: "
          "swiftdeliver/v1/couriers/<their-uuid>/deliveries/+/position")
    return 0


if __name__ == "__main__":
    sys.exit(main())

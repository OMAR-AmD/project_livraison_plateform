#!/usr/bin/env python3
"""
MQTT GPS simulator — publishes courier positions over TLS (8883) on the
semantic topic

    swiftdeliver/v1/couriers/{courierId}/deliveries/{deliveryId}/position

Authenticates with a per-courier MQTT identity: the username is the courier
UUID (provisioned with scripts/provision_mqtt_courier.py) and the broker ACL
only lets that identity write under its own /couriers/{courierId}/ prefix.

Uses a tiny built-in MQTT 3.1.1 publisher over a TLS socket (pure Python
stdlib; no paho-mqtt needed). Each fix advances at --speed-mps for --interval
seconds, so the implied speed is honest for the trajectory model.

Example:
    python scripts/provision_mqtt_courier.py --courier-id <uuid>
    python scripts/mqtt_gps_simulator.py \
        --courier-id <uuid> --delivery-id <uuid> \
        --from-lat 33.5891 --from-lng -7.6311 --to-lat 33.556 --to-lng -7.6 \
        --steps 8 --interval 1.0 --speed-mps 8.0
"""
import argparse
import json
import math
import os
import socket
import ssl
import struct
import sys
import time
from datetime import datetime, timezone
from pathlib import Path

DEFAULT_CAFILE = str(Path(__file__).resolve().parent.parent / "infra" / "mosquitto" / "certs" / "ca.crt")


def encode_remaining_length(n):
    out = bytearray()
    while True:
        digit = n % 128
        n //= 128
        if n > 0:
            digit |= 0x80
        out.append(digit)
        if n == 0:
            return bytes(out)


def encode_string(text):
    data = text.encode("utf-8")
    return struct.pack("!H", len(data)) + data


def connect_packet(client_id, username=None, password=None):
    flags = 0x02  # clean session
    if username:
        flags |= 0x80
        if password is not None:
            flags |= 0x40
    variable = encode_string("MQTT") + bytes([4, flags]) + struct.pack("!H", 60)
    payload = encode_string(client_id)
    if username:
        payload += encode_string(username)
        if password is not None:
            payload += encode_string(password)
    body = variable + payload
    return b"\x10" + encode_remaining_length(len(body)) + body


def publish_packet(topic, payload):
    body = encode_string(topic) + payload
    return b"\x30" + encode_remaining_length(len(body)) + body


def haversine_m(lat1, lng1, lat2, lng2):
    r = 6371000.0
    dlat = math.radians(lat2 - lat1)
    dlng = math.radians(lng2 - lng1)
    a = (math.sin(dlat / 2) ** 2
         + math.cos(math.radians(lat1)) * math.cos(math.radians(lat2))
         * math.sin(dlng / 2) ** 2)
    return 2 * r * math.asin(min(1.0, math.sqrt(a)))


def topic_for(courier_id, delivery_id):
    return f"swiftdeliver/v1/couriers/{courier_id}/deliveries/{delivery_id}/position"


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--broker", default="localhost")
    parser.add_argument("--port", type=int, default=8883)
    parser.add_argument("--cafile", default=DEFAULT_CAFILE)
    parser.add_argument("--client-id", default="swiftdeliver-mqtt-sim")
    # Per-courier identity: username = courier UUID (provisioned in Mosquitto).
    parser.add_argument("--username", default=None)
    parser.add_argument("--password", default=os.environ.get("MQTT_COURIER_PASSWORD", "swiftdeliver-mqtt-demo"))
    parser.add_argument("--courier-id", required=True)
    parser.add_argument("--delivery-id", required=True)
    parser.add_argument("--from-lat", type=float, required=True)
    parser.add_argument("--from-lng", type=float, required=True)
    parser.add_argument("--to-lat", type=float, required=True)
    parser.add_argument("--to-lng", type=float, required=True)
    parser.add_argument("--steps", type=int, default=10)
    parser.add_argument("--interval", type=float, default=1.0)
    parser.add_argument("--speed-mps", type=float, default=8.0)
    args = parser.parse_args()

    username = args.username or args.courier_id
    total = haversine_m(args.from_lat, args.from_lng, args.to_lat, args.to_lng)
    if total <= 0:
        print("from and to positions are identical", file=sys.stderr)
        return 1
    step_m = min(args.speed_mps * args.interval, total / max(1, args.steps))
    topic = topic_for(args.courier_id, args.delivery_id)

    context = ssl.create_default_context(cafile=args.cafile)
    with socket.create_connection((args.broker, args.port), timeout=10) as raw_sock:
        with context.wrap_socket(raw_sock, server_hostname=args.broker) as sock:
            sock.sendall(connect_packet(args.client_id, username, args.password))
            connack = sock.recv(4)
            if len(connack) < 4 or connack[0] != 0x20 or connack[3] != 0:
                print(f"unexpected CONNACK: {connack!r}", file=sys.stderr)
                return 2
            print(f"TLS connected to {args.broker}:{args.port} as {username}; publishing to {topic}")
            print(f"route {total:.0f} m, {args.steps} fixes, {step_m:.1f} m per fix "
                  f"({step_m / args.interval:.1f} m/s every {args.interval}s)")

            for seq in range(args.steps):
                frac = min(1.0, (seq * step_m) / total)
                lat = args.from_lat + (args.to_lat - args.from_lat) * frac
                lng = args.from_lng + (args.to_lng - args.from_lng) * frac
                payload = json.dumps({
                    "latitude": round(lat, 6),
                    "longitude": round(lng, 6),
                    "seq": seq,
                    "fixAt": datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
                }).encode("utf-8")
                sock.sendall(publish_packet(topic, payload))
                print(f"  fix {seq + 1}/{args.steps}: {lat:.6f}, {lng:.6f}")
                time.sleep(args.interval)
            sock.sendall(b"\xe0\x00")  # DISCONNECT
    return 0


if __name__ == "__main__":
    sys.exit(main())

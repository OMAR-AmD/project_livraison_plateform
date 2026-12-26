# MQTT GPS telemetry — semantic topic design

GPS fixes can arrive over HTTP (`PATCH /api/v1/courier/deliveries/{id}/location`)
or over MQTT through the Mosquitto broker. Both transports feed the **same**
`DeliveryService.updateCourierLocation(...)` path, so ownership checks,
`IN_TRANSIT` enforcement, the Redis latest position, route breadcrumbs,
scoring, the score trail, the time-series store and alerts behave identically.

## Topic grammar

```
swiftdeliver / v1 / couriers / {courierId} / deliveries / {deliveryId} / position
```

| Level | Example | Meaning |
|---|---|---|
| product | `swiftdeliver` | fixed root namespace |
| version | `v1` | payload/contract version (evolvable without breaking consumers) |
| entity | `couriers` | subject of the stream |
| entity id | `8f14e45f-…` | courier UUID (must be a UUID) |
| sub-entity | `deliveries` | delivery the fix belongs to |
| sub-entity id | `c9f0f895-…` | delivery UUID (must be a UUID) |
| event | `position` | telemetry event type |

Why this shape:

- **Self-describing and routable**: a subscriber can wildcard
  `swiftdeliver/v1/couriers/+/deliveries/+/position`; future events
  (`…/status`, `…/proof`) sit beside `position` without changing the tree.
- **Strict parsing**: `MqttTopic.parse` accepts exactly 7 levels with a known
  prefix, known event and UUID identifiers; anything else is rejected before
  touching the database.
- **No PII in the topic**: identifiers only; the position travels in the payload.

Other planned leaf events (not implemented yet): `…/deliveries/{id}/status`,
`…/deliveries/{id}/proof`. Only `position` is consumed today.

## Payload (`position`, JSON, UTF-8)

```json
{ "latitude": 33.5731, "longitude": -7.5898, "seq": 12, "fixAt": "2026-12-26T10:00:00Z" }
```

- `latitude`, `longitude` are required numbers (WGS-84).
- `seq` and `fixAt` are optional metadata ignored by the backend today.
- Broker delivery: **QoS 1** (at-least-once). The receiver tolerates duplicates:
  a repeated fix simply refreshes the latest position and appends one more
  breadcrumb/score/TSDB point; the rate rule (`k=3 OR ≥0.97`) does not fire on
  a single duplicated point.

## Running it

```powershell
docker compose up -d mosquitto influxdb
# backend has MQTT_ENABLED=true and MQTT_BROKER_URL=tcp://mosquitto:1883 in compose
python scripts/mqtt_gps_simulator.py --courier-id <uuid> --delivery-id <uuid> \
    --from-lat 33.5891 --from-lng -7.6311 --to-lat 33.556 --to-lng -7.6 --steps 8
```

The simulator uses a tiny built-in MQTT 3.1.1 publisher (pure Python stdlib,
QoS 0) — no `paho-mqtt` install required.

## Security

The local broker is **not anonymous anymore**: `allow_anonymous false`,
password file for two users (`simulator` may only write position telemetry,
`backend` may only read it via ACL), and the port is bound to host loopback
(`127.0.0.1:1883`). The default demo password is `swiftdeliver-mqtt-demo`
(override with `MQTT_PASSWORD`), documented as local-only credentials.

Remaining hardening for anything beyond localhost: TLS listener
(`listener 8883` + `cafile`/`certfile`/`keyfile`), per-courier credentials so
one courier cannot publish under another's `{courierId}` prefix (ACL pattern
`swiftdeliver/v1/couriers/%u/...`), and a non-default password file.

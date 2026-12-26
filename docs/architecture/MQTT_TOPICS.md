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
# one-time: local CA + server certificate (certs/ is gitignored)
powershell -ExecutionPolicy Bypass -File scripts/gen_mqtt_certs.ps1

docker compose up -d mosquitto influxdb
# provision an MQTT identity for each courier (username = courier UUID)
python scripts/provision_mqtt_courier.py --all
# backend has MQTT_ENABLED=true, MQTT_BROKER_URL=ssl://mosquitto:8883,
# MQTT_USERNAME=backend, MQTT_CA_CERT_PATH=/certs/ca.crt in compose
python scripts/mqtt_gps_simulator.py --courier-id <uuid> --delivery-id <uuid> \
    --from-lat 33.5891 --from-lng -7.6311 --to-lat 33.556 --to-lng -7.6 --steps 8
```

The simulator uses a tiny built-in MQTT 3.1.1 publisher (pure Python stdlib)
over TLS with CA verification — no `paho-mqtt` install required. It
authenticates with the courier's MQTT identity (username = courier UUID,
password from `MQTT_COURIER_PASSWORD`, default demo password
`swiftdeliver-mqtt-demo`).

## Security

- **TLS only**: listener `8883` with a local CA (`scripts/gen_mqtt_certs.ps1`,
  server cert SAN `localhost`, `mosquitto`, `127.0.0.1`); the broker port is
  bound to host loopback (`127.0.0.1:8883`). The backend trusts the CA from a
  mounted PEM file and connects with `ssl://mosquitto:8883`.
- **Authentication required**: `allow_anonymous false`, password file seeded
  with the `backend` user only; couriers are provisioned individually with
  `scripts/provision_mqtt_courier.py` (username = courier UUID).
- **Per-courier ACL**: `pattern write swiftdeliver/v1/couriers/%u/deliveries/+/position`
  means a courier identity can only publish under its own courier UUID prefix;
  `backend` is read-only on the telemetry tree.
- Certificates live in `infra/mosquitto/certs/` and are gitignored; the demo
  password is local-only. For production, rotate credentials per courier and
  run `mosquitto_passwd` through your secret manager.

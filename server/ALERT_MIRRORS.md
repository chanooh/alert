# Read-only Mac notification mirrors

Mirrors are optional and disabled unless `ALERT_MIRRORS_FILE` is configured.
The original device ID, signature, queue and acknowledgement behavior remain
unchanged. Each mirror gets a separate event ID, device ID, HMAC key, topic and
queue record. Default-device alerts, including local watchdog alerts, are
mirrored. Explicit alerts to other device IDs are not recursively mirrored.

## Server configuration

Provide `ALERT_MIRRORS_FILE` as the path to a private JSON file outside the
repository and mount it read-only into the Alert server if it runs in a
container. The file is read on startup:

```json
[
  { "deviceId": "friend-device-id", "hmacSecret": "REPLACE_WITH_INDEPENDENT_RANDOM_SECRET" }
]
```

Use a fresh random secret of at least 32 bytes for each mirror, distinct from
every other device's key. Protect the file and never commit or print the keys.
IDs may contain ASCII letters, numbers, `.`, `_`, `:` and `-`; MQTT wildcard
characters and duplicate IDs are rejected. Removing a mirror or rotating its
key cancels its old pending mirror records on server restart.

Set `MIRROR_MQTT_URL` to a separate broker. The server connects over `mqtts://`
unless the broker is on the same network namespace's loopback interface, where
`mqtt://127.0.0.1:<port>` is accepted. Configure
`MIRROR_MQTT_USERNAME` and `MIRROR_MQTT_PASSWORD` for the server's publisher
account. A container's loopback is not the host's loopback. A mirror
configuration with no broker or the same URL as the primary is invalid.
Invalid configuration disables new mirrors and reports `mirrorConfigError` in
`/health`, but the primary service continues; pending mirrors are preserved.
Notifications created while the mirror configuration is invalid are not
retroactively mirrored. Explicit non-primary targets return HTTP 503 until
the configuration is fixed.

For deployments that explicitly accept plaintext transport, set
`MIRROR_ALLOW_INSECURE_MQTT=true` to permit a separate `mqtt://` broker. MQTT
credentials and event contents are then visible on that network path; HMAC
authenticates events but does not encrypt them. TLS remains the default.

Run the mirror broker separately from the original broker. Prefer TLS for
the friend's network connection, disable anonymous login, and give each friend
a unique MQTT account with read access only to `alert/<their-device-id>/events`.
The server publisher needs write access to the configured mirror topics. A
valid certificate trusted by the friend's Mac and by Node is required for
`mqtts://`. Send the friend only their mirror ID, mirror HMAC key, broker URL
and their own MQTT username/password over a secure channel. Do not share the
primary HMAC key, the Alert admin/API token, server credentials or WalletVault.
The separate-instance configuration and topic ACL examples are
[`mosquitto.mirror.example.conf`](mosquitto.mirror.example.conf) and
[`mosquitto.mirror.acl.example`](mosquitto.mirror.acl.example). Supply a real
password file, usernames, device IDs and certificate outside the repository;
the examples alone do not configure or start a broker.

The existing primary broker may still allow anonymous access. A separate
mirror broker does not secure that old listener: migrate existing clients to
authenticated, encrypted access and restrict the old port before granting an
untrusted third party access. Do not switch the old listener off without first
verifying your existing Android and Mac connections.

## Delivery semantics

Primary alerts continue to use the existing retry/ACK flow. Mirror messages
are retried while the mirror broker is unavailable, with a separate publishing
slot so a mirror outage does not use the primary publisher's slots. Once the
broker acknowledges publishing, the mirror record is `brokered`; this means
broker acceptance, **not** confirmed delivery to the friend's Mac. Mac clients
use clean MQTT sessions, so messages published while the friend's app is offline
are not guaranteed to be recovered. Primary and mirror records share the same
Alert data file and disk, so resource exhaustion can still affect both.

`/health` retains the original `pendingAlerts` meaning and exposes mirror
connection and queue status separately as `mirrorMqtt` and
`pendingMirrorAlerts`. The optional `ALERT_DATA_FILE` overrides the alert data
path for isolated tests; do not point production at an old snapshot.

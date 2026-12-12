#!/usr/bin/env bash
set -euo pipefail
tag="$1"
dir="$2"
net="alert-test-$tag"
broker="$net-mqtt"
svc="$net-http"
dir="$(cd "$dir" && pwd)"
work="$(mktemp -d)"
created=0
trap 'if [[ $created == 1 ]]; then docker rm -f "$svc" "$broker" >/dev/null 2>&1 || :; docker network rm "$net" >/dev/null 2>&1 || :; fi; rm -r "$work"' EXIT
chmod 755 "$work"
printf 'listener 1883\nallow_anonymous true\npersistence false\n' > "$work/mosquitto.conf"
printf '%064d\n' 1 > "$work/watchdog-token"
chmod 644 "$work/"*
docker network create --internal "$net" >/dev/null
created=1
broker_args=(-d --name "$broker" --network "$net" --network-alias mqtt-test --memory 64m
  -v "$work/mosquitto.conf:/mosquitto/config/mosquitto.conf:ro"
  docker.m.daocloud.io/library/eclipse-mosquitto:2)
alert_args=(-d --name "$svc" --network "$net" --memory 512m --cpus 1
  -v "$work/watchdog-token:/tmp/wm-token:ro"
  -v "$dir/staging-wallet-monitor.mjs:/app/staging-wallet-monitor.mjs:ro"
  -e WM_WATCHDOG_TOKEN_FILE=/tmp/wm-token -e ADMIN_API_KEY=fixture-admin -e DEVICE_ID=fixture-device
  -e DEVICE_API_TOKEN=fixture-device-token -e DEVICE_HMAC_SECRET=fixture-secret -e MQTT_URL=mqtt://mqtt-test
  "server-alert-server:$tag")
docker run "${broker_args[@]}" >/dev/null
docker run "${alert_args[@]}" >/dev/null
for _ in $(seq 1 20); do
  if docker exec "$svc" node -e 'fetch("http://127.0.0.1:8787/health").then(r=>r.json()).then(r=>{if(!r.mqtt)process.exitCode=1}).catch(()=>process.exitCode=1)'; then
    docker exec "$svc" node /app/staging-wallet-monitor.mjs
    exit 0
  fi
  sleep 1
done
docker logs "$svc" >&2
exit 1

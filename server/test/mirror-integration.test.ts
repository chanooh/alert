import assert from "node:assert/strict";
import { spawn } from "node:child_process";
import { once } from "node:events";
import { mkdtemp, readFile, rm, writeFile } from "node:fs/promises";
import net from "node:net";
import { tmpdir } from "node:os";
import { join } from "node:path";
import test from "node:test";
import { signAlert, type SignedAlert } from "../src/security.js";

async function waitUntil(predicate: () => boolean | Promise<boolean>, timeoutMs = 8000): Promise<void> {
  const until = Date.now() + timeoutMs;
  while (Date.now() < until) {
    if (await predicate()) return;
    await new Promise((resolve) => setTimeout(resolve, 30));
  }
  throw new Error("Timed out waiting for local fixture");
}

test("local MQTT fanout uses per-device signatures without acknowledging the primary", async () => {
  const dir = await mkdtemp(join(tmpdir(), "alert-fanout-integration-"));
  const events: Array<{ broker: string; topic: string; alert: SignedAlert }> = [];
  const sockets = new Set<net.Socket>();
  const mirrorSockets = new Set<net.Socket>();
  const createBroker = (name: string) => net.createServer((socket) => {
    sockets.add(socket);
    if (name === "mirror") mirrorSockets.add(socket);
    socket.on("close", () => { sockets.delete(socket); mirrorSockets.delete(socket); });
    let buffer = Buffer.alloc(0);
    socket.on("data", (data) => {
      buffer = Buffer.concat([buffer, data]);
      while (buffer.length >= 2) {
        let length = 0, multiplier = 1, offset = 1, byte = 0;
        do {
          if (offset >= buffer.length || offset > 4) return;
          byte = buffer[offset++]; length += (byte & 127) * multiplier; multiplier *= 128;
        } while (byte & 128);
        if (buffer.length < offset + length) return;
        const head = buffer[0], packet = buffer.subarray(offset, offset + length);
        buffer = buffer.subarray(offset + length);
        switch (head >> 4) {
          case 1: socket.write(Buffer.from([0x20, 0x02, 0x00, 0x00])); break;
          case 8: socket.write(Buffer.from([0x90, 0x03, packet[0], packet[1], 0x01])); break;
          case 3: {
            const n = packet.readUInt16BE(0), topic = packet.subarray(2, 2 + n).toString();
            const qos = (head >> 1) & 3, id = qos ? packet.subarray(2 + n, 4 + n) : null;
            const body = packet.subarray(2 + n + (qos ? 2 : 0));
            events.push({ broker: name, topic, alert: JSON.parse(body.toString()) as SignedAlert });
            if (id) socket.write(Buffer.from([0x40, 0x02, id[0], id[1]]));
            break;
          }
          case 12: socket.write(Buffer.from([0xd0, 0])); break;
        }
      }
    });
  });
  const broker = createBroker("primary"), mirrorBroker = createBroker("mirror");
  await new Promise<void>((resolve) => broker.listen(0, "127.0.0.1", resolve));
  await new Promise<void>((resolve) => mirrorBroker.listen(0, "127.0.0.1", resolve));
  const mqttPort = (broker.address() as net.AddressInfo).port;
  const mirrorPort = (mirrorBroker.address() as net.AddressInfo).port;
  const reserve = net.createServer();
  await new Promise<void>((resolve) => reserve.listen(0, "127.0.0.1", resolve));
  const httpPort = (reserve.address() as net.AddressInfo).port;
  await new Promise<void>((resolve, reject) => reserve.close((error) => error ? reject(error) : resolve()));
  const dataFile = join(dir, "alerts.json"), mirrorFile = join(dir, "mirrors.json");
  const primarySecret = "p".repeat(40), mirrorSecret = "m".repeat(40), adminKey = "admin-fixture", token = "token-fixture";
  await writeFile(mirrorFile, JSON.stringify([{ deviceId: "friend", hmacSecret: mirrorSecret }]));
  const env = { PATH: process.env.PATH, HOME: process.env.HOME, PORT: String(httpPort), MQTT_URL: `mqtt://127.0.0.1:${mqttPort}`,
    DEVICE_ID: "primary", DEVICE_API_TOKEN: token, DEVICE_HMAC_SECRET: primarySecret, ADMIN_API_KEY: adminKey,
    ALERT_MIRRORS_FILE: mirrorFile, MIRROR_MQTT_URL: `mqtt://127.0.0.1:${mirrorPort}`, ALERT_DATA_FILE: dataFile };
  const child = spawn(process.execPath, ["--import", "tsx", "src/index.ts"], {
    cwd: process.cwd(), stdio: ["ignore", "ignore", "pipe"], env,
  });
  const exited = once(child, "exit");
  let mirrorClosed = false;
  let errors = "";
  child.stderr?.on("data", (data) => { errors += String(data).slice(0, 1000); });
  try {
    const base = `http://127.0.0.1:${httpPort}`;
    await waitUntil(async () => { if (child.exitCode !== null) throw new Error(`fixture exited: ${errors}`); return fetch(`${base}/health`).then(async (r) => r.ok && (await r.json() as { mirrorMqtt: boolean }).mirrorMqtt).catch(() => false); });
    const response = await fetch(`${base}/api/alerts`, { method:"POST", headers:{"content-type":"application/json","x-api-key":adminKey},
      body:JSON.stringify({level:"warning",title:"fixture",message:"test"}) });
    assert.equal(response.status, 202);
    const { id } = await response.json() as { id: string };
    await waitUntil(() => new Set(events.map((event) => event.topic)).size === 2);
    const primary = events.find((event) => event.topic === "alert/primary/events")!.alert;
    const mirror = events.find((event) => event.topic === "alert/friend/events")!.alert;
    assert.equal(events.find((event) => event.topic === "alert/primary/events")!.broker, "primary");
    assert.equal(events.find((event) => event.topic === "alert/friend/events")!.broker, "mirror");
    assert.equal(primary.id, id);
    assert.notEqual(primary.id, mirror.id);
    assert.equal(primary.signature, signAlert(primary, primarySecret).signature);
    assert.equal(mirror.signature, signAlert(mirror, mirrorSecret).signature);
    assert.notEqual(mirror.signature, signAlert(mirror, primarySecret).signature);
    await waitUntil(async () => {
      const rows = JSON.parse(await readFile(dataFile, "utf8")) as Array<{ id:string; status:string }>;
      return rows.some((row) => row.id === mirror.id && row.status === "brokered");
    });
    const before = JSON.parse(await readFile(dataFile, "utf8")) as Array<{ id:string; status:string }>;
    assert.equal(before.find((row) => row.id === primary.id)?.status, "pending");
    const ack = await fetch(`${base}/api/alerts/${id}/ack`, { method:"POST", headers:{"content-type":"application/json","authorization":`Bearer ${token}`},
      body:JSON.stringify({deviceId:"primary"}) });
    assert.equal(ack.status, 200);
    for (const socket of mirrorSockets) socket.destroy();
    await new Promise<void>((resolve) => mirrorBroker.close(() => resolve()));
    mirrorClosed = true;
    await waitUntil(() => fetch(`${base}/health`).then(async (r) => !(await r.json() as {mirrorMqtt:boolean}).mirrorMqtt));
    const second = await fetch(`${base}/api/alerts`, { method:"POST", headers:{"content-type":"application/json","x-api-key":adminKey},
      body:JSON.stringify({level:"warning",title:"while mirror offline",message:"test"}) });
    assert.equal(second.status, 202);
    const secondId = (await second.json() as {id:string}).id;
    await waitUntil(() => events.some((event) => event.broker === "primary" && event.alert.id === secondId));
    const health = await fetch(`${base}/health`).then((r) => r.json()) as {pendingAlerts:number; pendingMirrorAlerts:number};
    assert.equal(health.pendingAlerts, 1);
    assert.equal(health.pendingMirrorAlerts, 1);
    child.kill("SIGTERM");
    await exited;
    await writeFile(mirrorFile, "not-json");
    const badConfig = spawn(process.execPath, ["--import", "tsx", "src/index.ts"], {
      cwd: process.cwd(), stdio: ["ignore", "ignore", "pipe"], env,
    });
    const badExit = once(badConfig, "exit");
    badConfig.stderr?.on("data", () => {});
    try {
      await waitUntil(async () => { if (badConfig.exitCode !== null) throw new Error("invalid-config fixture exited");
        return fetch(`${base}/health`).then(async (r) => (await r.json() as {mirrorConfigError?:boolean}).mirrorConfigError === true).catch(() => false); });
      const primaryOnly = await fetch(`${base}/api/alerts`, { method:"POST", headers:{"content-type":"application/json","x-api-key":adminKey},
        body:JSON.stringify({level:"warning",title:"bad mirror config",message:"test"}) });
      assert.equal(primaryOnly.status, 202);
      const thirdId = (await primaryOnly.json() as {id:string}).id;
      await waitUntil(() => events.some((event) => event.broker === "primary" && event.alert.id === thirdId));
      const targeted = await fetch(`${base}/api/alerts`, { method:"POST", headers:{"content-type":"application/json","x-api-key":adminKey},
        body:JSON.stringify({level:"warning",title:"targeted",message:"test",deviceId:"friend"}) });
      assert.equal(targeted.status, 503);
      const stillPending = JSON.parse(await readFile(dataFile, "utf8")) as Array<{ deliveryMode?:string; status:string }>;
      assert.ok(stillPending.some((row) => row.deliveryMode === "mirror" && row.status === "pending"));
    } finally { badConfig.kill("SIGTERM"); await badExit; }
    await writeFile(mirrorFile, JSON.stringify([{deviceId:"friend",hmacSecret:mirrorSecret}]));
    const offlineMirror = spawn(process.execPath, ["--import", "tsx", "src/index.ts"], {
      cwd: process.cwd(), stdio: ["ignore", "ignore", "pipe"], env,
    });
    const offlineExit = once(offlineMirror, "exit");
    offlineMirror.stderr?.on("data", () => {});
    try {
      await waitUntil(async () => { if (offlineMirror.exitCode !== null) throw new Error("offline-mirror fixture exited");
        return fetch(`${base}/health`).then(async (r) => { const h = await r.json() as {mqtt:boolean;mirrorMqtt:boolean}; return h.mqtt && !h.mirrorMqtt; }).catch(() => false); });
      const normal = await fetch(`${base}/api/alerts`, { method:"POST", headers:{"content-type":"application/json","x-api-key":adminKey},
        body:JSON.stringify({level:"warning",title:"mirror offline at startup",message:"test"}) });
      assert.equal(normal.status, 202);
      const normalId = (await normal.json() as {id:string}).id;
      await waitUntil(() => events.some((event) => event.broker === "primary" && event.alert.id === normalId));
    } finally { offlineMirror.kill("SIGTERM"); await offlineExit; }
  } finally {
    child.kill("SIGTERM");
    await exited;
    for (const socket of sockets) socket.destroy();
    await new Promise<void>((resolve) => broker.close(() => resolve()));
    if (!mirrorClosed) await new Promise<void>((resolve) => mirrorBroker.close(() => resolve()));
    await rm(dir, { recursive:true, force:true });
  }
});

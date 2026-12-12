import assert from "node:assert/strict";
import { mkdtemp, rm } from "node:fs/promises";
import { tmpdir } from "node:os";
import { join } from "node:path";
import test from "node:test";
import { makeMirrorAlerts, mirrorBrokerUrl, parseMirrors } from "../src/mirrors.js";
import { signAlert } from "../src/security.js";
import { AlertStore } from "../src/store.js";

const originalSecret = "primary-secret-" + "p".repeat(32);
const mirrorSecret = "mirror-secret-" + "m".repeat(32);

test("mirrors have independent identity and sign all structured content with their own key", () => {
  const config = parseMirrors([{ deviceId: "friend-mac", hmacSecret: mirrorSecret }], "primary", originalSecret);
  const trade = { version: 1 as const, chainId: 56, txHash: "0x" + "a".repeat(64),
    wallet: "0x" + "b".repeat(40), token: "0x" + "c".repeat(40), target: "", kind: "curve-buy" };
  const base = { id: "primary-id", deviceId: "primary", level: "warning" as const, title: "Buy", message: "Example",
    createdAt: 42, trade, walletEvent: JSON.stringify({ kind: "curve-buy" }) };
  const source = signAlert(base, originalSecret);
  const [mirror] = makeMirrorAlerts(source, "primary", config, () => "mirror-id");
  const expected = signAlert({ ...base, id: "mirror-id", deviceId: "friend-mac" }, mirrorSecret);
  assert.deepEqual(mirror, expected);
  assert.notEqual(mirror.signature, source.signature);
  assert.notEqual(mirror.walletEventSignature, source.walletEventSignature);
  assert.deepEqual(makeMirrorAlerts(mirror, "primary", config), []);
});

test("mirror configuration rejects shared keys, duplicate IDs and MQTT topic injection", () => {
  for (const candidate of [
    [{deviceId:"primary", hmacSecret:mirrorSecret}],
    [{deviceId:"friend/#", hmacSecret:mirrorSecret}],
    [{deviceId:"friend", hmacSecret:originalSecret}],
    [{deviceId:"friend", hmacSecret:"short"}],
    [{deviceId:"friend", hmacSecret:mirrorSecret}, {deviceId:"friend", hmacSecret:mirrorSecret}],
    [{deviceId:"friend1", hmacSecret:mirrorSecret}, {deviceId:"friend2", hmacSecret:mirrorSecret}],
  ]) assert.throws(() => parseMirrors(candidate, "primary", originalSecret), /Invalid alert mirror configuration/);
  assert.deepEqual(parseMirrors([], "primary", originalSecret), []);
});

test("mirror transport requires a separate broker and TLS except on loopback", () => {
  assert.equal(mirrorBrokerUrl("mqtt://127.0.0.1:1884", "mqtt://127.0.0.1:1883"), "mqtt://127.0.0.1:1884");
  assert.equal(mirrorBrokerUrl("mqtts://broker.example:8883", "mqtt://127.0.0.1:1883"), "mqtts://broker.example:8883");
  assert.equal(mirrorBrokerUrl("mqtt://mirror:1883", "mqtt://primary:1883", true), "mqtt://mirror:1883");
  assert.throws(() => mirrorBrokerUrl("mqtt://mirror:1883", "mqtt://primary:1883"));
  assert.throws(() => mirrorBrokerUrl("mqtt://primary:1883", "mqtt://primary:1883", true));
  for (const url of ["mqtt://example.com:1883", "mqtt://127.0.0.1:1883", "mqtts://u:p@example.com", "https://example.com"]) {
    assert.throws(() => mirrorBrokerUrl(url, "mqtt://127.0.0.1:1883"));
  }
});

test("revoked mirror records are cancelled without affecting primary alerts", async () => {
  const dir = await mkdtemp(join(tmpdir(), "alert-mirror-revoke-"));
  try {
    const store = new AlertStore(join(dir, "alerts.json")), now = Date.now();
    await store.init();
    const source = signAlert({ id:"source", deviceId:"primary", level:"warning", title:"x", message:"y", createdAt:now }, originalSecret);
    const copies = makeMirrorAlerts(source, "primary", [{deviceId:"friend",hmacSecret:mirrorSecret}], () => "mirror");
    await store.addBatch(source, copies);
    await store.cancelInvalidMirrors(() => false);
    assert.equal(store.get("mirror")?.status, "cancelled");
    assert.equal(store.get("source")?.status, "pending");
    assert.deepEqual(store.pendingForRetry(now).map((row) => row.id), ["source"]);
  } finally { await rm(dir, {recursive:true,force:true}); }
});

test("mirror broker acceptance survives restart without acknowledging primary", async () => {
  const dir = await mkdtemp(join(tmpdir(), "alert-mirrors-"));
  try {
    const path = join(dir, "alerts.json"), now = Date.now();
    const source = signAlert({ id:"source", deviceId:"primary", level:"urgent", title:"title", message:"body", createdAt:now }, originalSecret);
    const [mirror] = makeMirrorAlerts(source, "primary", [{deviceId:"friend",hmacSecret:mirrorSecret}], () => "mirror");
    const store = new AlertStore(path);
    await store.init();
    await store.addBatch(source, [mirror]);
    assert.equal(store.pendingForRetry(now).length, 2);
    await store.markMirrorBrokered(mirror.id, now + 1);
    assert.equal(store.get(source.id)?.status, "pending");
    assert.equal(store.get(mirror.id)?.status, "brokered");
    assert.equal(store.get(mirror.id)?.ackedAt, null);
    const restored = new AlertStore(path);
    await restored.init();
    assert.deepEqual(restored.pendingForRetry(now + 1000).map((row) => row.id), ["source"]);
    assert.equal(restored.get(mirror.id)?.deliveryMode, "mirror");
  } finally { await rm(dir, { recursive:true, force:true }); }
});

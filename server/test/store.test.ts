import assert from "node:assert/strict";
import { EventEmitter } from "node:events";
import { mkdtemp, readFile, rename, rm, writeFile } from "node:fs/promises";
import { tmpdir } from "node:os";
import { join } from "node:path";
import test from "node:test";
import { AlertMqttPublisher } from "../src/mqtt.js";
import { signAlert } from "../src/security.js";
import { AlertStore } from "../src/store.js";

test("structured trade context survives persistence and retry", async () => {
  const dir = await mkdtemp(join(tmpdir(), "alert-trade-store-"));
  const file = join(dir, "alerts.json");
  try {
    const trade = {version:1 as const, chainId:33002, txHash:"0x"+"a".repeat(64),
      wallet:"0x"+"b".repeat(40), token:"0x"+"c".repeat(40), target:"", kind:"curve-candidate"};
    const alert = signAlert({id:"id",deviceId:"device",level:"warning",createdAt:1,
      title:"title",message:"message",trade},"secret");
    const store = new AlertStore(file);
    await store.init();
    await store.add(alert);
    const restored = new AlertStore(file);
    await restored.init();
    assert.deepEqual(restored.get("id")?.trade, trade);
    assert.deepEqual(restored.pendingForRetry(1)[0]?.trade, trade);
  } finally { await rm(dir, {recursive:true,force:true}); }
});

test("store persists pending state, retry metadata, and ACK", async () => {
  const dir = await mkdtemp(join(tmpdir(), "alert-store-"));
  const file = join(dir, "alerts.json");
  try {
    const createdAt = 1_700_000_000_000;
    const alert = signAlert(
      {
        id: "evt-store-1",
        deviceId: "device-test",
        level: "critical",
        title: "Test",
        message: "Persist me",
        createdAt,
      },
      "test-secret",
    );

    const store = new AlertStore(file);
    await store.init();
    await store.add(alert);

    assert.equal(store.get(alert.id)?.status, "pending");
    assert.deepEqual(store.pendingForRetry(createdAt), [store.get(alert.id)]);

    await store.markSent(alert.id, createdAt + 1_000);
    assert.equal(store.get(alert.id)?.attempts, 1);
    assert.equal(store.pendingForRetry(createdAt + 20_000).length, 0);
    assert.equal(store.pendingForRetry(createdAt + 31_000).length, 1);

    await store.acknowledge(alert.id, createdAt + 32_000);
    assert.equal(store.get(alert.id)?.status, "acked");
    assert.equal(store.pendingForRetry(createdAt + 60_000).length, 0);

    const reloaded = new AlertStore(file);
    await reloaded.init();
    assert.equal(reloaded.get(alert.id)?.status, "acked");
    assert.equal(reloaded.get(alert.id)?.attempts, 1);

    const persisted = JSON.parse(await readFile(file, "utf8"));
    assert.equal(persisted[0].id, alert.id);
  } finally {
    await rm(dir, { recursive: true, force: true });
  }
});

test("historical vendor-fallback fields are ignored without losing ACK state", async () => {
  const dir = await mkdtemp(join(tmpdir(), "alert-store-migration-"));
  const file = join(dir, "alerts.json");
  try {
    const createdAt = 1_700_000_000_000;
    const alert = signAlert(
      { id: "evt-existing", deviceId: "device-test", level: "urgent", title: "Urgent", message: "Persisted", createdAt },
      "test-secret",
    );
    await writeFile(file, JSON.stringify([{
      ...alert,
      status: "pending", attempts: 2, lastSentAt: createdAt, ackedAt: null,
      fallbackDueAt: createdAt, miPush: { status: "sent" },
    }]));
    const store = new AlertStore(file);
    await store.init();
    assert.equal(store.get(alert.id)?.attempts, 2);
    await store.acknowledge(alert.id, createdAt + 7_000);
    assert.equal(store.get(alert.id)?.status, "acked");
  } finally {
    await rm(dir, { recursive: true, force: true });
  }
});

test("burst concurrent writes coalesce without losing records or state updates", async () => {
  const dir = await mkdtemp(join(tmpdir(), "alert-store-burst-"));
  const file = join(dir, "alerts.json");
  try {
    const store = new AlertStore(file);
    await store.init();
    const base = 1_700_000_000_000;
    const alerts = Array.from({ length: 120 }, (_, i) =>
      signAlert(
        {
          id: `evt-burst-${i}`,
          deviceId: "device-test",
          level: "info",
          title: `Burst ${i}`,
          message: `Message ${i}`,
          createdAt: base + i,
        },
        "test-secret",
      ),
    );

    await Promise.all(alerts.map((alert) => store.add(alert)));
    await Promise.all(alerts.slice(0, 60).map((alert, i) => store.markSent(alert.id, base + 1000 + i)));
    await Promise.all(alerts.slice(0, 30).map((alert, i) => store.acknowledge(alert.id, base + 2000 + i)));

    const reloaded = new AlertStore(file);
    await reloaded.init();
    assert.equal(reloaded.list().length, 120);
    assert.equal(reloaded.get("evt-burst-0")?.status, "acked");
    assert.equal(reloaded.get("evt-burst-29")?.status, "acked");
    assert.equal(reloaded.get("evt-burst-30")?.status, "pending");
    assert.equal(reloaded.get("evt-burst-30")?.attempts, 1);
    assert.equal(reloaded.get("evt-burst-119")?.status, "pending");
    assert.equal(reloaded.get("evt-burst-119")?.attempts, 0);
  } finally {
    await rm(dir, { recursive: true, force: true });
  }
});

test("failed coalesced flush rolls back before the next queued flush snapshots disk state", async () => {
  const dir = await mkdtemp(join(tmpdir(), "alert-store-rollback-"));
  const file = join(dir, "alerts.json");
  try {
    let writeCount = 0;
    const gates: Array<() => void> = [];
    const store = new AlertStore(file, {
      writeSnapshot: async (tempPath, targetPath, payload) => {
        const idx = ++writeCount;
        await new Promise<void>((resolve) => {
          gates.push(resolve);
        });
        if (idx === 2) {
          throw Object.assign(new Error("simulated EIO"), { code: "EIO" });
        }
        await writeFile(tempPath, payload, { encoding: "utf8", mode: 0o600 });
        await rename(tempPath, targetPath);
      },
    });
    await store.init();
    const mk = (id: string, createdAt: number) =>
      signAlert({ id, deviceId: "device-test", level: "warning", title: id, message: id, createdAt }, "test-secret");

    // 1. Start write #1 (in flight on gate 0), queue write #2 while #1 is in flight.
    const p1 = store.add(mk("evt-1", 1000));
    const p2 = store.add(mk("evt-2", 2000));
    assert.equal(gates.length, 1);

    // 2. Complete write #1 -> write #2 starts (on gate 1). Queue write #3 while #2 is in flight.
    gates.shift()!();
    await p1;
    await new Promise((r) => setImmediate(r));
    assert.equal(gates.length, 1);
    const p3 = store.add(mk("evt-3", 3000));

    // 3. Fail write #2 with EIO -> write #2 must roll back BEFORE write #3 takes its snapshot!
    gates.shift()!();
    await assert.rejects(p2, /simulated EIO/);
    await new Promise((r) => setImmediate(r));
    assert.equal(gates.length, 1);

    // 4. Complete write #3 -> disk and memory must contain ONLY evt-1 and evt-3 (never failed evt-2).
    gates.shift()!();
    await p3;

    assert.deepEqual(store.list().map((r) => r.id), ["evt-3", "evt-1"]);
    const reloaded = new AlertStore(file);
    await reloaded.init();
    assert.deepEqual(reloaded.list().map((r) => r.id), ["evt-3", "evt-1"]);
  } finally {
    await rm(dir, { recursive: true, force: true });
  }
});

test("store bounds settled history retention while never pruning pending alerts", async () => {
  const dir = await mkdtemp(join(tmpdir(), "alert-store-prune-"));
  const file = join(dir, "alerts.json");
  try {
    const store = new AlertStore(file, { maxSettledRecords: 5 });
    await store.init();
    for (let i = 0; i < 10; i++) {
      const a = signAlert({ id: `settled-${i}`, deviceId: "d", level: "info", title: "t", message: "m", createdAt: 1000 + i }, "s");
      await store.add(a);
      await store.acknowledge(a.id, 2000 + i);
    }
    for (let i = 0; i < 3; i++) {
      const p = signAlert({ id: `pending-${i}`, deviceId: "d", level: "warning", title: "t", message: "m", createdAt: 500 + i }, "s");
      await store.add(p);
    }
    const reloaded = new AlertStore(file, { maxSettledRecords: 5 });
    await reloaded.init();
    const ids = reloaded.list().map((r) => r.id);
    assert.equal(ids.length, 8);
    assert.deepEqual(ids.filter((id) => id.startsWith("pending-")).sort(), ["pending-0", "pending-1", "pending-2"]);
    assert.deepEqual(ids.filter((id) => id.startsWith("settled-")).sort(), ["settled-5", "settled-6", "settled-7", "settled-8", "settled-9"]);
  } finally {
    await rm(dir, { recursive: true, force: true });
  }
});

test("MQTT acknowledgement async failure is caught without causing unhandledRejection", async () => {
  const publisher = new AlertMqttPublisher("mqtt://127.0.0.1:1883");
  const fakeClient = new EventEmitter() as EventEmitter & { connected: boolean; subscribe: (t: string, o: unknown, cb: (e?: Error) => void) => void };
  fakeClient.connected = true;
  fakeClient.subscribe = (_t, _o, cb) => cb();
  let unhandled: unknown = null;
  const onUnhandled = (reason: unknown) => { unhandled = reason; };
  process.on("unhandledRejection", onUnhandled);
  try {
    (publisher as unknown as { client: unknown }).client = fakeClient;
    await publisher.subscribeAcknowledgements(async () => {
      throw Object.assign(new Error("EIO ack failure"), { code: "EIO" });
    });
    publisher.handleMessage("alert/dev/ack", Buffer.from("{}"));
    await new Promise((r) => setTimeout(r, 20));
    assert.equal(unhandled, null);
  } finally {
    process.off("unhandledRejection", onUnhandled);
  }
});

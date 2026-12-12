import assert from "node:assert/strict";
import { mkdtemp, readFile, rm, writeFile } from "node:fs/promises";
import { tmpdir } from "node:os";
import { join } from "node:path";
import test from "node:test";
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

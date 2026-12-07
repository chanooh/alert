import { randomUUID } from "node:crypto";
import { readFileSync } from "node:fs";
import express from "express";
import { AlertMqttPublisher } from "./mqtt.js";
import {
  secureEqual,
  parseTradeContext,
  signAlert,
  type SignedAcknowledgement,
  type SignedAlert,
  verifyAcknowledgement,
} from "./security.js";
import { AlertStore } from "./store.js";
import { parseWalletEvent } from "./wallet-event.js";
import { makeMirrorAlerts, mirrorBrokerUrl, parseMirrors, type AlertMirror } from "./mirrors.js";

const required = (name: string): string => {
  const value = process.env[name]?.trim();
  if (!value) throw new Error(`Missing required environment variable: ${name}`);
  return value;
};

const port = Number(process.env.PORT || 8787);
const adminApiKey = required("ADMIN_API_KEY");
const defaultDeviceId = required("DEVICE_ID");
const deviceApiToken = required("DEVICE_API_TOKEN");
const hmacSecret = required("DEVICE_HMAC_SECRET");
const mqttUrl = required("MQTT_URL");
const mirrorFile = process.env.ALERT_MIRRORS_FILE;
let mirrors: AlertMirror[] = [];
let mirrorMqttUrl: string | undefined;
let mirrorConfigError = false;
if (mirrorFile) {
  try {
    mirrors = parseMirrors(JSON.parse(readFileSync(mirrorFile, "utf8")), defaultDeviceId, hmacSecret);
    const configured = process.env.MIRROR_MQTT_URL?.trim();
    if (mirrors.length && !configured) throw new Error("Mirror MQTT URL missing");
    mirrorMqttUrl = mirrors.length ? mirrorBrokerUrl(configured!, mqttUrl, process.env.MIRROR_ALLOW_INSECURE_MQTT === "true") : undefined;
  } catch {
    mirrors = [];
    mirrorMqttUrl = undefined;
    mirrorConfigError = true;
    console.error("Mirror configuration invalid; mirroring disabled");
  }
}
const mirrorIds = new Set(mirrors.map((mirror) => mirror.deviceId));
const mirrorKeys = new Map(mirrors.map((mirror) => [mirror.deviceId, mirror.hmacSecret]));
const healthTokenFile = process.env.WM_WATCHDOG_TOKEN_FILE;
const healthToken = healthTokenFile ? readFileSync(healthTokenFile, "utf8").trim() : undefined;
if (healthTokenFile && !/^[0-9a-f]{64}$/.test(healthToken ?? "")) throw new Error("invalid WalletMonitor watchdog credential");
const healthMessages: Record<string, string> = {
  locked: "主机重启后监听器等待解锁，请在 Mac 上解锁。",
  down: "WalletMonitor 未运行，请检查 systemd 和容器日志。",
  stale: "监听状态未刷新，请检查对应链的扫描进程。",
  lag: "RPC 或本地扫描落后于可见区块，请检查对应链。",
  proxy: "服务器本地代理端口不可用，请检查代理进程。",
  rpc: "对应链的 RPC 持续无法读取，请检查节点状态。",
  backlog: "通知队列积压，请检查 Alert API 或下游。",
  mqtt: "Alert 的 MQTT 连接中断，请检查消息服务。",
  recovered: "故障期间未能送出告警，现已恢复。详情可查服务器日志。",
};

const store = new AlertStore(process.env.ALERT_DATA_FILE || new URL("../data/alerts.json", import.meta.url).pathname);
await store.init();
if (!mirrorConfigError) await store.cancelInvalidMirrors((record) => {
  const secret = mirrorKeys.get(record.deviceId);
  if (!secret) return false;
  const expected = signAlert(record, secret);
  return secureEqual(record.signature, expected.signature) &&
    (!record.walletEvent || secureEqual(record.walletEventSignature, expected.walletEventSignature!));
});

const publisher = new AlertMqttPublisher(
  mqttUrl,
  process.env.MQTT_USERNAME,
  process.env.MQTT_PASSWORD,
);
await publisher.connect();
const mirrorPublisher = mirrors.length && mirrorMqttUrl ? new AlertMqttPublisher(
  mirrorMqttUrl, process.env.MIRROR_MQTT_USERNAME, process.env.MIRROR_MQTT_PASSWORD,
) : null;
if (mirrorPublisher) void mirrorPublisher.connect().catch(() => console.error("Mirror MQTT connection unavailable; will retry"));
await publisher.subscribeAcknowledgements(async (topic, payload) => {
  let acknowledgement: SignedAcknowledgement;
  try {
    acknowledgement = JSON.parse(payload.toString("utf8")) as SignedAcknowledgement;
  } catch {
    return;
  }

  if (topic !== `alert/${acknowledgement.deviceId}/ack` || mirrorIds.has(acknowledgement.deviceId)) return;
  if (!verifyAcknowledgement(acknowledgement, hmacSecret)) return;

  const record = store.get(acknowledgement.id);
  if (!record || record.deviceId !== acknowledgement.deviceId) return;
  await store.acknowledge(record.id, Date.now());
});

const app = express();
app.disable("x-powered-by");
app.use(express.json({ limit: "32kb" }));

const levels = new Set(["info", "warning", "urgent", "critical"] as const);
const publishing = new Set<string>();
const publishingMirrors = new Set<string>();
const retryDelayUntil = new Map<string, number>();
const priority = { critical: 0, urgent: 1, warning: 2, info: 3 };
function flushDeliveries(): void {
  if (!publisher.isConnected() && !mirrorPublisher?.isConnected()) return;
  const now = Date.now();
  for (const [id, retryAt] of retryDelayUntil) if (retryAt <= now) retryDelayUntil.delete(id);
  const ready = store.pendingForRetry(now)
    .filter(record => !publishing.has(record.id) && !publishingMirrors.has(record.id) && !retryDelayUntil.has(record.id))
    .sort((a, b) => priority[a.level] - priority[b.level] || a.createdAt - b.createdAt);
  const primary = publisher.isConnected() ? ready.filter(record => record.deliveryMode !== "mirror").slice(0, Math.max(0, 4 - publishing.size)) : [];
  const copies = mirrorPublisher?.isConnected() ? ready.filter(record => record.deliveryMode === "mirror").slice(0, Math.max(0, 1 - publishingMirrors.size)) : [];
  for (const record of [...primary, ...copies]) {
    const active = record.deliveryMode === "mirror" ? publishingMirrors : publishing;
    active.add(record.id);
    void (async () => {
      let timer: ReturnType<typeof setTimeout> | undefined;
      try {
        await Promise.race([
          (record.deliveryMode === "mirror" ? mirrorPublisher! : publisher).publish(record),
          new Promise<never>((_, reject) => { timer = setTimeout(() => reject(new Error("publish timeout")), 5000); }),
        ]);
        if (record.deliveryMode === "mirror") await store.markMirrorBrokered(record.id, Date.now());
        else await store.markSent(record.id, Date.now());
      } catch {
        retryDelayUntil.set(record.id, Date.now() + 10_000);
        console.error("MQTT publish deferred", record.id);
      } finally {
        clearTimeout(timer);
        active.delete(record.id);
        setImmediate(flushDeliveries);
      }
    })();
  }
}

app.get("/health", (_req, res) => {
  res.json({
    ok: true,
    mqtt: publisher.isConnected(),
    ...(mirrorPublisher ? { mirrorMqtt: mirrorPublisher.isConnected() } : {}),
    ...(mirrorConfigError ? { mirrorConfigError: true } : {}),
    pendingAlerts: store.list().filter((item) => item.status === "pending" && item.deliveryMode !== "mirror").length,
    pendingMirrorAlerts: store.list().filter((item) => item.status === "pending" && item.deliveryMode === "mirror").length,
  });
});

app.post("/api/alerts", async (req, res) => {
  const address = req.socket.remoteAddress;
  const isHealth = !!healthToken && (address === "127.0.0.1" || address === "::ffff:127.0.0.1")
    && secureEqual(req.header("x-wm-watchdog-key"), healthToken);
  if (!isHealth && !secureEqual(req.header("x-api-key"), adminApiKey)) {
    res.status(401).json({ error: "unauthorized" });
    return;
  }

  const reason = req.body?.health, scope = req.body?.scope;
  if (isHealth && (typeof reason !== "string" || !Object.hasOwn(healthMessages, reason) ||
      typeof scope !== "string" || !/^[a-z][a-z0-9-]{0,29}$/.test(scope))) {
    res.status(400).json({ error: "invalid health finding" });
    return;
  }
  const level = isHealth ? "warning" : String(req.body?.level || "").toLowerCase();
  const title = isHealth ? "WalletMonitor · 运行状态" : String(req.body?.title || "").trim();
  const message = isHealth ? `${scope}: ${healthMessages[reason]}` : String(req.body?.message || "").trim();
  const deviceId = isHealth ? defaultDeviceId : String(req.body?.deviceId || defaultDeviceId).trim();
  if (mirrorConfigError && deviceId !== defaultDeviceId) {
    res.status(503).json({ error: "mirror configuration unavailable" });
    return;
  }

  if (!levels.has(level as SignedAlert["level"]) || !title || !message || !deviceId) {
    res.status(400).json({ error: "level, title, message and deviceId are required" });
    return;
  }
  if (title.length > 160 || message.length > 4000 || deviceId.length > 128) {
    res.status(400).json({ error: "payload too large" });
    return;
  }
  let trade, walletEvent;
  try {
    trade = isHealth ? undefined : parseTradeContext(req.body?.trade);
    walletEvent = isHealth ? undefined : parseWalletEvent(req.body?.walletEvent);
    if (trade && walletEvent) {
      const event = req.body.walletEvent;
      if (event.family !== "evm" || event.chainId !== trade.chainId || event.txId !== trade.txHash || event.wallet !== trade.wallet)
        throw new Error("inconsistent event");
    }
  }
  catch { res.status(400).json({ error: "invalid alert context" }); return; }

  const unsigned = {
    id: randomUUID(),
    deviceId,
    level: level as SignedAlert["level"],
    title,
    message,
    createdAt: Date.now(),
    ...(trade ? { trade } : {}),
    ...(walletEvent ? { walletEvent } : {}),
  };
  const signingSecret = mirrorKeys.get(deviceId) ?? hmacSecret;
  const alert = signAlert(unsigned, signingSecret);
  const copies = makeMirrorAlerts(alert, defaultDeviceId, mirrors);
  await store.addBatch(alert, copies, mirrorIds.has(deviceId));
  res.status(202).json({ id: alert.id, status: "queued" });
  setImmediate(flushDeliveries);
});

app.post("/api/alerts/:id/ack", async (req, res) => {
  const authorization = req.header("authorization") || "";
  const token = authorization.startsWith("Bearer ") ? authorization.slice(7) : undefined;
  if (!secureEqual(token, deviceApiToken)) {
    res.status(401).json({ error: "unauthorized" });
    return;
  }

  const record = store.get(req.params.id);
  if (!record) {
    res.status(404).json({ error: "alert not found" });
    return;
  }
  if (record.deliveryMode === "mirror") {
    res.status(403).json({ error: "mirror does not accept acknowledgements" });
    return;
  }
  if (String(req.body?.deviceId || "") !== record.deviceId) {
    res.status(403).json({ error: "device mismatch" });
    return;
  }

  const acknowledged = await store.acknowledge(record.id, Date.now());
  res.json({ id: acknowledged!.id, status: acknowledged!.status, ackedAt: acknowledged!.ackedAt });
});

setInterval(flushDeliveries, 10_000).unref();

app.listen(port, "0.0.0.0", () => {
  console.log(`alert server listening on :${port}`);
});

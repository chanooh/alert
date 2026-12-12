import { randomUUID } from "node:crypto";
import { signAlert, type SignedAlert } from "./security.js";

export type AlertMirror = { deviceId: string; hmacSecret: string };

export function mirrorBrokerUrl(raw: string, primary: string, allowInsecure = false): string {
  let url: URL;
  try { url = new URL(raw); } catch { throw new Error("Invalid mirror MQTT URL"); }
  const local = ["localhost", "127.0.0.1", "[::1]"].includes(url.hostname.toLowerCase());
  if (!url.hostname || url.username || url.password || url.hash || url.search ||
      !(url.protocol === "mqtts:" || url.protocol === "mqtt:" && (local || allowInsecure)) || raw === primary) {
    throw new Error("Mirror MQTT must use a separate broker and TLS outside loopback");
  }
  return raw;
}

export function parseMirrors(value: unknown, defaultDeviceId: string, defaultSecret: string): AlertMirror[] {
  if (!Array.isArray(value) || value.length > 20) throw new Error("Invalid alert mirror configuration");
  const ids = new Set([defaultDeviceId]);
  const secrets = new Set([defaultSecret]);
  return value.map((row: unknown) => {
    if (!row || typeof row !== "object" || Array.isArray(row)) throw new Error("Invalid alert mirror configuration");
    const entry = row as Record<string, unknown>;
    const { deviceId, hmacSecret } = entry;
    if (Object.keys(entry).sort().join(",") !== "deviceId,hmacSecret" ||
        typeof deviceId !== "string" || !/^[A-Za-z0-9._:-]{1,128}$/.test(deviceId) || ids.has(deviceId) ||
        typeof hmacSecret !== "string" || hmacSecret.trim() !== hmacSecret || Buffer.byteLength(hmacSecret) < 32 || secrets.has(hmacSecret)) {
      throw new Error("Invalid alert mirror configuration");
    }
    ids.add(deviceId);
    secrets.add(hmacSecret);
    return { deviceId, hmacSecret };
  });
}

export function makeMirrorAlerts(
  source: SignedAlert, defaultDeviceId: string, mirrors: AlertMirror[], makeId: () => string = randomUUID,
): SignedAlert[] {
  if (source.deviceId !== defaultDeviceId) return [];
  return mirrors.map(({ deviceId, hmacSecret }) => signAlert({
    id: makeId(), deviceId, level: source.level, title: source.title, message: source.message,
    createdAt: source.createdAt, ...(source.trade ? { trade: source.trade } : {}),
    ...(source.walletEvent ? { walletEvent: source.walletEvent } : {}),
  }, hmacSecret));
}

import { createHmac, timingSafeEqual } from "node:crypto";
import { signWalletEvent } from "./wallet-event.js";

export type SignedAlert = {
  id: string;
  deviceId: string;
  level: "info" | "warning" | "urgent" | "critical";
  title: string;
  message: string;
  createdAt: number;
  trade?: TradeContext;
  walletEvent?: string;
  walletEventSignature?: string;
  signature: string;
};

export type TradeContext = {
  version: 1;
  chainId: number;
  txHash: string;
  wallet: string;
  token: string;
  target: string;
  kind: string;
};

export function parseTradeContext(value: unknown): TradeContext | undefined {
  if (value === undefined) return undefined;
  if (!value || typeof value !== "object" || Array.isArray(value)) throw new Error("invalid trade context");
  const v = value as Record<string, unknown>;
  const address = (x: unknown) => typeof x === "string" && /^0x[0-9a-f]{40}$/.test(x);
  if (v.version !== 1 || !Number.isSafeInteger(v.chainId) || (v.chainId as number) <= 0 ||
      typeof v.txHash !== "string" || !/^0x[0-9a-f]{64}$/.test(v.txHash) ||
      !address(v.wallet) || !(v.token === "" || address(v.token)) || !(v.target === "" || address(v.target)) ||
      typeof v.kind !== "string" || !/^[a-z][a-z0-9-]{0,39}$/.test(v.kind) ||
      Object.keys(v).sort().join(",") !== "chainId,kind,target,token,txHash,version,wallet") throw new Error("invalid trade context");
  return { version: 1, chainId: v.chainId as number, txHash: v.txHash, wallet: v.wallet as string, token: v.token as string, target: v.target as string, kind: v.kind };
}

export type SignedAcknowledgement = {
  id: string;
  deviceId: string;
  acknowledgedAt: number;
  signature: string;
};

export function canonicalAlert(alert: Omit<SignedAlert, "signature">): string {
  const fields = [
    alert.id,
    alert.deviceId,
    alert.level,
    String(alert.createdAt),
    alert.title,
    alert.message,
  ];
  if (alert.trade) fields.push("trade-v1", String(alert.trade.version), String(alert.trade.chainId),
    alert.trade.txHash, alert.trade.wallet, alert.trade.token, alert.trade.target, alert.trade.kind);
  return fields.join("\n");
}

export function signAlert(
  alert: Omit<SignedAlert, "signature">,
  secret: string,
): SignedAlert {
  const signature = createHmac("sha256", secret)
    .update(canonicalAlert(alert), "utf8")
    .digest("hex");
  return { ...alert, signature, ...(alert.walletEvent ? {
    walletEventSignature: signWalletEvent(alert.walletEvent, signature, secret),
  } : {}) };
}

export function canonicalAcknowledgement(
  acknowledgement: Omit<SignedAcknowledgement, "signature">,
): string {
  return [
    acknowledgement.id,
    acknowledgement.deviceId,
    String(acknowledgement.acknowledgedAt),
  ].join("\n");
}

export function verifyAcknowledgement(
  acknowledgement: SignedAcknowledgement,
  secret: string,
): boolean {
  if (
    !acknowledgement.id ||
    !acknowledgement.deviceId ||
    !Number.isFinite(acknowledgement.acknowledgedAt) ||
    !/^[a-f0-9]{64}$/i.test(acknowledgement.signature)
  ) {
    return false;
  }
  const expected = createHmac("sha256", secret)
    .update(canonicalAcknowledgement(acknowledgement), "utf8")
    .digest("hex");
  return secureEqual(acknowledgement.signature.toLowerCase(), expected);
}

export function secureEqual(actual: string | undefined, expected: string): boolean {
  if (!actual) return false;
  const a = Buffer.from(actual);
  const b = Buffer.from(expected);
  return a.length === b.length && timingSafeEqual(a, b);
}

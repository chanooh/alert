import { createHmac } from "node:crypto";

type RecordValue = Record<string, unknown>;
const text = (v: unknown, length: number): v is string =>
  typeof v === "string" && !!v.trim() && Array.from(v).length <= length && !/[\x00-\x1f\x7f]/.test(v);
const pattern = (v: unknown, regex: RegExp): v is string => typeof v === "string" && regex.test(v);
const integer = (v: unknown, min = 0) => Number.isSafeInteger(v) && Number(v) >= min;
const object = (v: unknown): v is RecordValue => !!v && typeof v === "object" && !Array.isArray(v);
const addr = /^0x[0-9a-f]{40}$/;
const hash = /^0x[0-9a-f]{64}$/;
const solAddr = /^[1-9A-HJ-NP-Za-km-z]{32,44}$/;
const solSig = /^[1-9A-HJ-NP-Za-km-z]{64,88}$/;
const btcAddr = /^(?:bc1[qp][02-9ac-hj-np-z]{38,58}|[13][1-9A-HJ-NP-Za-km-z]{25,34})$/;
const btcHash = /^[0-9a-f]{64}$/;
const btcAsset = /^[a-z0-9][a-z0-9:._/@-]{0,79}$/i;
const slug = /^[a-z][a-z0-9-]{0,39}$/;

export function parseWalletEvent(value: unknown): string | undefined {
  if (value === undefined) return undefined;
  if (!object(value)) throw new Error("invalid wallet event");
  const v = value;
  const solana = v.family === "solana";
  const btc = v.family === "btc";
  const address = solana ? solAddr : btc ? btcAddr : addr;
  const asset = (x: unknown) => x === "native" || pattern(x, address) || (btc && pattern(x, btcAsset));
  const invalid = () => new Error("invalid wallet event");
  if (v.version !== 1 || !text(v.eventId, 384) || !pattern(v.chain, slug) || !pattern(v.kind, slug) ||
      !(solana ? v.chain === "solana" && v.chainId === undefined :
        btc ? v.chain === "btc" && v.chainId === undefined :
        v.family === "evm" && v.chain !== "solana" && v.chain !== "btc" && integer(v.chainId, 1)) ||
      !pattern(v.txId, solana ? solSig : btc ? btcHash : hash) || !integer(v.blockHeight) || !integer(v.observedAt, 1) ||
      !(v.direction === "buy" || v.direction === "sell" || v.direction === "unknown") ||
      !(v.state === "tentative" || v.state === "final") ||
      !Array.isArray(v.groups) || v.groups.length > 12 || !v.groups.every(g => text(g, 80)) ||
      !Array.isArray(v.flows) || v.flows.length > 12) throw invalid();
  const result: RecordValue = {
    version: 1, eventId: v.eventId, family: v.family, chain: v.chain, txId: v.txId,
    blockHeight: v.blockHeight, observedAt: v.observedAt, kind: v.kind, groups: v.groups,
    direction: v.direction, state: v.state,
  };
  for (const [name, valid] of Object.entries({
    chainId: (x: unknown) => integer(x, 1), blockHash: (x: unknown) => pattern(x, solana ? solAddr : btc ? btcHash : hash),
    wallet: (x: unknown) => pattern(x, address), target: (x: unknown) => pattern(x, address), asset,
    selector: (x: unknown) => pattern(x, /^0x[0-9a-f]{8}$/),
    protocol: (x: unknown) => text(x, 80), confidence: (x: unknown) => text(x, 120),
    destination: (x: unknown) => text(x, 80), sourceChain: (x: unknown) => text(x, 40),
    sourceTx: (x: unknown) => pattern(x, hash) || pattern(x, solSig) || pattern(x, btcHash),
    tokenId: (x: unknown) => pattern(x, /^\d{1,78}$/), reason: (x: unknown) => text(x, 280),
  })) {
    if (v[name] === undefined) continue;
    if (!valid(v[name])) throw invalid();
    result[name] = v[name];
  }
  result.flows = v.flows.map((leg: unknown) => {
    if (!object(leg) || (leg.direction !== "in" && leg.direction !== "out") || !asset(leg.asset) ||
        !pattern(leg.atoms, /^[1-9]\d{0,77}$/) ||
        (leg.symbol !== undefined && !text(leg.symbol, 24)) ||
        (leg.decimals !== undefined && (!integer(leg.decimals) || Number(leg.decimals) > 255))) throw invalid();
    const { direction, asset: legAsset, atoms, symbol, decimals } = leg;
    return { direction, asset: legAsset, atoms, symbol, decimals };
  });
  if (Object.keys(v).some(name => !Object.hasOwn(result, name))) throw invalid();
  const bytes = Buffer.from(JSON.stringify(result));
  if (bytes.length > 8192) throw invalid();
  return bytes.toString("base64url");
}

export function signWalletEvent(blob: string, envelopeSignature: string, secret: string): string {
  return createHmac("sha256", secret).update(`wm-event-v1\n${envelopeSignature.toLowerCase()}\n${blob}`).digest("hex");
}

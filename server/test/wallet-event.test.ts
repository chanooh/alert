import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import test from "node:test";
import { signAlert, type SignedAlert } from "../src/security.js";
import { parseWalletEvent, signWalletEvent } from "../src/wallet-event.js";

const fixture = JSON.parse(readFileSync(new URL("../../protocol-fixtures/wallet-event-v1.json", import.meta.url), "utf8")) as SignedAlert;
const details = JSON.parse(Buffer.from(fixture.walletEvent!, "base64url").toString());

test("WalletMonitor v1 leaves the immutable legacy signature alone and binds the extension to that alert", () => {
  const {signature, walletEventSignature, walletEvent, ...base} = fixture;
  assert.equal(parseWalletEvent(details), walletEvent);
  assert.equal(signAlert(base, "test-secret").signature, signature);
  assert.deepEqual(signAlert({...base, walletEvent}, "test-secret"), fixture);
  assert.notEqual(signWalletEvent(walletEvent!, signature, "another-secret"), walletEventSignature);
  assert.notEqual(signAlert({...base, id:"another-event", walletEvent}, "test-secret").walletEventSignature, walletEventSignature);
});

test("malformed, oversized or unknown wallet contexts are not signed", () => {
  assert.equal(parseWalletEvent(undefined), undefined);
  for (const payload of [
    {...details, version:2}, {...details, txId:"bad"}, {...details, direction:["buy"]},
    {...details, flows:[{...details.flows[0], atoms:1}]}, {...details, flows:[{...details.flows[0], decimals:256}]},
    {...details, groups:Array(13).fill("test")}, {...details, unknown:"nope"},
  ]) assert.throws(() => parseWalletEvent(payload));
  const solana = {...details, family:"solana", chain:"solana", chainId:undefined, asset:undefined, wallet:undefined,
    txId:"aB".repeat(44)};
  delete solana.chainId; delete solana.asset; delete solana.wallet;
  assert.equal(JSON.parse(Buffer.from(parseWalletEvent(solana)!, "base64url").toString()).txId, solana.txId);
  const btc = {...details, family:"btc", chain:"btc", chainId:undefined,
    txId:"ab".repeat(32),
    blockHash:"00".repeat(8) + "cd".repeat(24),
    wallet:"bc1p" + "q".repeat(58),
    target:"bc1q" + "p".repeat(38),
    asset:"alkanes:29ff7f818c",
    flows:[{direction:"out", asset:"native", atoms:"500000", symbol:"BTC", decimals:8}]};
  delete btc.chainId;
  const parsedBtc = JSON.parse(Buffer.from(parseWalletEvent(btc)!, "base64url").toString());
  assert.equal(parsedBtc.family, "btc");
  assert.equal(parsedBtc.txId, btc.txId);
  assert.equal(parsedBtc.wallet, btc.wallet);
});

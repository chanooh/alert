import assert from "node:assert/strict";
import { createHmac } from "node:crypto";
import test from "node:test";
import {
  canonicalAcknowledgement,
  canonicalAlert,
  parseTradeContext,
  secureEqual,
  signAlert,
  verifyAcknowledgement,
} from "../src/security.js";

test("canonical alert and HMAC signature are stable", () => {
  const unsigned = {
    id: "evt-test-1",
    deviceId: "device-test",
    level: "critical" as const,
    createdAt: 1_700_000_000_000,
    title: "Critical test",
    message: "Line one\nLine two",
  };
  const expectedCanonical = [
    "evt-test-1",
    "device-test",
    "critical",
    "1700000000000",
    "Critical test",
    "Line one\nLine two",
  ].join("\n");

  assert.equal(canonicalAlert(unsigned), expectedCanonical);

  const expectedSignature = createHmac("sha256", "test-secret")
    .update(expectedCanonical, "utf8")
    .digest("hex");
  assert.equal(signAlert(unsigned, "test-secret").signature, expectedSignature);
});

test("trade context is validated and included in the signed content", () => {
  const trade = parseTradeContext({version:1,chainId:33002,txHash:"0x"+"a".repeat(64),
    wallet:"0x"+"b".repeat(40),token:"0x"+"c".repeat(40),target:"",kind:"curve-candidate"})!;
  const base={id:"id",deviceId:"device",level:"warning" as const,createdAt:1,title:"title",message:"message"};
  const signed=signAlert({...base,trade},"secret");
  assert.equal(signed.signature,"3b0baa563069d161883ee2e207511a88dd5b091843d5b938b0ec6eab62910c8b");
  assert.notEqual(signed.signature,signAlert({...base,trade:{...trade,chainId:56}},"secret").signature);
  assert.notEqual(signed.signature,signAlert({...base,trade:{...trade,token:""}},"secret").signature);
  assert.notEqual(signed.signature,signAlert({...base,trade:{...trade,target:"0x"+"d".repeat(40)}},"secret").signature);
  assert.throws(()=>parseTradeContext({...trade,chainId:0}));
  assert.throws(()=>parseTradeContext({...trade,token:"bad"}));
  assert.throws(()=>parseTradeContext({...trade,extra:"unsigned"}));
});

test("secureEqual accepts exact token and rejects malformed tokens", () => {
  assert.equal(secureEqual("token-123", "token-123"), true);
  assert.equal(secureEqual("token-12x", "token-123"), false);
  assert.equal(secureEqual("short", "token-123"), false);
  assert.equal(secureEqual(undefined, "token-123"), false);
});

test("MQTT acknowledgement signatures are stable and reject tampering", () => {
  const acknowledgement = {
    id: "evt-ack-1",
    deviceId: "device-test",
    acknowledgedAt: 1_700_000_000_000,
  };
  const canonical = ["evt-ack-1", "device-test", "1700000000000"].join("\n");
  const signature = createHmac("sha256", "test-secret").update(canonical, "utf8").digest("hex");

  assert.equal(canonicalAcknowledgement(acknowledgement), canonical);
  assert.equal(verifyAcknowledgement({ ...acknowledgement, signature }, "test-secret"), true);
  assert.equal(
    verifyAcknowledgement({ ...acknowledgement, deviceId: "other-device", signature }, "test-secret"),
    false,
  );
});

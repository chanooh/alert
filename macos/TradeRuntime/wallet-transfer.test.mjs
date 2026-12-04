import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { decryptWalletTransfer, encryptWalletTransfer } from './wallet-transfer.mjs';

const fixture = JSON.parse(readFileSync(new URL('../../protocol-fixtures/wallet-transfer-v1.json', import.meta.url), 'utf8'));
const testKey = Buffer.alloc(32);
testKey[31] = 1;

test('decrypts cross-platform fixture with a Unicode password', async () => {
  assert.deepEqual(await decryptWalletTransfer(fixture, '\u6d4b\u8bd5\u5bc6\u7801-123'), testKey);
});

test('randomized export round trips and rejects a wrong password or tampering', async () => {
  const a = await encryptWalletTransfer(testKey, 'test password');
  const b = await encryptWalletTransfer(testKey, 'test password');
  assert.notEqual(a.ciphertext, b.ciphertext);
  assert.deepEqual(await decryptWalletTransfer(a, 'test password'), testKey);
  await assert.rejects(decryptWalletTransfer(a, 'wrong password'));
  const bytes = Buffer.from(a.ciphertext, 'base64');
  bytes[0] ^= 1;
  await assert.rejects(decryptWalletTransfer({ ...a, ciphertext: bytes.toString('base64') }, 'test password'));
});

test('rejects invalid keys and invalid format', async () => {
  await assert.rejects(encryptWalletTransfer(Buffer.alloc(32), 'test'));
  await assert.rejects(encryptWalletTransfer(Buffer.alloc(32, 255), 'test'));
  await assert.rejects(decryptWalletTransfer({ ...fixture, iterations: 1 }, 'test'));
  await assert.rejects(decryptWalletTransfer({ ...fixture, salt: 'invalid' }, 'test'));
});

import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtemp, readFile, rm, stat, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { exportWalletFile } from './wallet-export.mjs';
import { decryptWalletTransfer } from './wallet-transfer.mjs';

test('exports an encrypted wallet through the loader without exposing its key', async () => {
  const dir = await mkdtemp(join(tmpdir(), 'alert-wallet-export-test-'));
  const path = join(dir, 'wallet.json');
  const secret = '0x' + '0'.repeat(63) + '1';
  const loader = { async load(name, factory) { assert.equal(name, 'PRIVATE_KEY'); return factory(secret); } };
  try {
    await exportWalletFile({ loader, password: 'example password', outputPath: path });
    const contents = await readFile(path, 'utf8');
    assert.equal(contents.includes(secret), false);
    assert.equal((await stat(path)).mode & 0o777, 0o600);
    const key = await decryptWalletTransfer(JSON.parse(contents), 'example password');
    assert.equal(key[31], 1);
    key.fill(0);
    await assert.rejects(exportWalletFile({ loader, password: 'example password', outputPath: path }), { code: 'EEXIST' });
    assert.equal(await readFile(path, 'utf8'), contents);
  } finally { await rm(dir, { recursive: true, force: true }); }
});

test('rejects an invalid loader key before creating a file', async () => {
  const dir = await mkdtemp(join(tmpdir(), 'alert-wallet-export-test-'));
  const path = join(dir, 'wallet.json');
  try {
    await assert.rejects(exportWalletFile({ loader: { load: (_name, factory) => factory('bad') }, password: 'password', outputPath: path }));
    await writeFile(path, 'available', { flag: 'wx' });
  } finally { await rm(dir, { recursive: true, force: true }); }
});

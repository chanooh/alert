import { open, unlink } from 'node:fs/promises';
import { encryptWalletTransfer } from './wallet-transfer.mjs';

/** The caller supplies a WalletVault loader and receives no plaintext key. */
export async function exportWalletFile({ loader, password, outputPath }) {
  if (!loader || typeof loader.load !== 'function' || typeof outputPath !== 'string' || !outputPath) throw new Error('Invalid wallet export request');
  const envelope = await loader.load('PRIVATE_KEY', async secret => {
    if (typeof secret !== 'string' || !/^(?:0x)?[a-fA-F0-9]{64}$/.test(secret)) throw new Error('Invalid EVM wallet key');
    const privateKey = Buffer.from(secret.replace(/^0x/, ''), 'hex');
    try { return await encryptWalletTransfer(privateKey, password); }
    finally { privateKey.fill(0); }
  });
  let file;
  try {
    file = await open(outputPath, 'wx', 0o600);
    await file.writeFile(`${JSON.stringify(envelope)}\n`, 'utf8');
    await file.sync();
  } catch (error) {
    if (file) {
      await file.close().catch(() => {});
      await unlink(outputPath).catch(() => {});
      file = undefined;
    }
    throw error;
  } finally { await file?.close(); }
}

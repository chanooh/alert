import { mkdirSync, readFileSync, openSync, writeFileSync, fsyncSync, closeSync, renameSync, unlinkSync } from 'node:fs';
import { join } from 'node:path';
import { randomUUID } from 'node:crypto';
import { RuntimeError } from './rpc.mjs';

const ownedLocks = new Map();
function acquireLock(directory) {
  const path = join(directory, 'worker.lock');
  if (ownedLocks.has(path)) return;
  for (let attempt = 0; attempt < 2; attempt++) {
    const nonce = randomUUID();
    try {
      const fd = openSync(path, 'wx', 0o600);
      try { writeFileSync(fd, JSON.stringify({ pid:process.pid, nonce })); fsyncSync(fd); }
      finally { closeSync(fd); }
      ownedLocks.set(path, nonce);
      return;
    } catch (error) {
      if (error.code !== 'EEXIST') throw new RuntimeError('JOURNAL_ERROR', 'Cannot acquire wallet worker lock');
      let owner;
      try { owner = JSON.parse(readFileSync(path, 'utf8')); }
      catch { throw new RuntimeError('WALLET_IN_USE', 'Wallet worker lock is unreadable'); }
      if (!Number.isSafeInteger(owner.pid) || owner.pid <= 0 || typeof owner.nonce !== 'string') throw new RuntimeError('WALLET_IN_USE', 'Wallet worker lock is invalid');
      try { process.kill(owner.pid, 0); throw new RuntimeError('WALLET_IN_USE', 'Another Alert trading worker is running'); }
      catch (probe) {
        if (probe.code !== 'ESRCH') throw probe instanceof RuntimeError ? probe : new RuntimeError('WALLET_IN_USE', 'Cannot verify wallet worker lock');
      }
      try {
        const current = JSON.parse(readFileSync(path, 'utf8'));
        if (current.pid !== owner.pid || current.nonce !== owner.nonce) throw new Error('lock changed');
        unlinkSync(path);
      } catch { throw new RuntimeError('WALLET_IN_USE', 'Wallet worker lock changed; retry initialization'); }
    }
  }
  throw new RuntimeError('WALLET_IN_USE', 'Unable to acquire wallet worker lock');
}

process.once('exit', () => {
  for (const [path, nonce] of ownedLocks) {
    try { if (JSON.parse(readFileSync(path, 'utf8')).nonce === nonce) unlinkSync(path); } catch { /* Already removed. */ }
  }
});

export class Journal {
  constructor(directory) {
    this.directory = directory; this.path = join(directory, 'intents.json');
    try {
      mkdirSync(directory, { recursive: true, mode: 0o700 });
      acquireLock(directory);
      try { this.entries = JSON.parse(readFileSync(this.path, 'utf8')); }
      catch (error) { if (error.code === 'ENOENT') this.entries = []; else throw error; }
      if (!Array.isArray(this.entries)) throw new Error('Invalid journal');
    } catch (error) { throw error instanceof RuntimeError ? error : new RuntimeError('JOURNAL_ERROR', 'Cannot open transaction journal'); }
  }
  save() {
    const temp = join(this.directory, `.intents-${randomUUID()}.tmp`);
    let fd;
    try {
      fd = openSync(temp, 'wx', 0o600); writeFileSync(fd, JSON.stringify(this.entries)); fsyncSync(fd); closeSync(fd); fd = undefined;
      renameSync(temp, this.path);
      const dirfd = openSync(this.directory, 'r'); try { fsyncSync(dirfd); } finally { closeSync(dirfd); }
    } catch { if (fd !== undefined) closeSync(fd); throw new RuntimeError('JOURNAL_ERROR', 'Cannot durably write transaction journal'); }
  }
  add(entry) { this.entries.push(entry); try { this.save(); } catch (error) { this.entries.pop(); throw error; } }
  update(hash, patch) {
    const entry = this.entries.find(e => e.txHash.toLowerCase() === hash.toLowerCase());
    if (entry) { Object.assign(entry, patch); this.save(); }
    return entry;
  }
}

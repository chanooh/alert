import { mkdir, readFile, rename, writeFile } from "node:fs/promises";
import { dirname } from "node:path";
import type { SignedAlert } from "./security.js";

export type AlertRecord = SignedAlert & {
  status: "pending" | "acked" | "brokered" | "cancelled";
  attempts: number;
  lastSentAt: number | null;
  ackedAt: number | null;
  deliveryMode?: "mirror";
};

export type AlertStoreOptions = {
  maxSettledRecords?: number;
  writeSnapshot?: (tempPath: string, filePath: string, payload: string) => Promise<void>;
};

async function defaultWriteSnapshot(tempPath: string, filePath: string, payload: string): Promise<void> {
  await writeFile(tempPath, payload, { encoding: "utf8", mode: 0o600 });
  await rename(tempPath, filePath);
}

export class AlertStore {
  private records = new Map<string, AlertRecord>();
  private activeFlush: Promise<void> | null = null;
  private queuedFlush: {
    promise: Promise<void>;
    resolve: () => void;
    reject: (error: unknown) => void;
    rollbacks: Array<() => void>;
  } | null = null;
  private pendingWrites = new Set<string>();
  private readonly maxSettledRecords: number;
  private readonly writeSnapshot: (tempPath: string, filePath: string, payload: string) => Promise<void>;

  constructor(private readonly filePath: string, options: AlertStoreOptions = {}) {
    const envLimit = Number(process.env.ALERT_MAX_SETTLED_RECORDS);
    const configured = options.maxSettledRecords ?? (Number.isFinite(envLimit) && envLimit > 0 ? envLimit : 2000);
    this.maxSettledRecords = Math.max(0, Math.floor(configured));
    this.writeSnapshot = options.writeSnapshot ?? defaultWriteSnapshot;
  }

  async init(): Promise<void> {
    await mkdir(dirname(this.filePath), { recursive: true });
    try {
      const raw = await readFile(this.filePath, "utf8");
      const parsed = JSON.parse(raw) as AlertRecord[];
      for (const record of parsed) {
        // Historical 0.2 records can contain vendor-fallback fields. Unknown
        // JSON properties are intentionally ignored while preserving alert state.
        this.records.set(record.id, record);
      }
      this.pruneSettled();
    } catch (error) {
      if ((error as NodeJS.ErrnoException).code !== "ENOENT") throw error;
    }
  }

  list(): AlertRecord[] {
    return [...this.records.values()].sort((a, b) => b.createdAt - a.createdAt);
  }

  get(id: string): AlertRecord | undefined {
    return this.records.get(id);
  }

  async add(alert: SignedAlert): Promise<AlertRecord> {
    return (await this.addBatch(alert, []))[0];
  }

  async addBatch(primary: SignedAlert, mirrors: SignedAlert[], primaryIsMirror = false): Promise<AlertRecord[]> {
    const all = [primary, ...mirrors];
    if (new Set(all.map((a) => a.id)).size !== all.length || all.some((a) => this.records.has(a.id))) throw new Error("Duplicate alert ID");
    const records: AlertRecord[] = all.map((alert, index) => ({
      ...alert, status: "pending", attempts: 0, lastSentAt: null, ackedAt: null,
      ...(index || primaryIsMirror ? { deliveryMode: "mirror" as const } : {}),
    }));
    for (const record of records) { this.pendingWrites.add(record.id); this.records.set(record.id, record); }
    const rollback = () => {
      for (const record of records) this.records.delete(record.id);
    };
    try {
      await this.persist(rollback);
    } finally {
      for (const record of records) this.pendingWrites.delete(record.id);
    }
    return records;
  }

  async markSent(id: string, sentAt: number): Promise<void> {
    const record = this.records.get(id);
    if (!record || record.status === "acked") return;
    record.attempts += 1;
    record.lastSentAt = sentAt;
    await this.persist();
  }

  async markMirrorBrokered(id: string, sentAt: number): Promise<void> {
    const record = this.records.get(id);
    if (!record || record.status !== "pending" || record.deliveryMode !== "mirror") return;
    const previous = { attempts: record.attempts, lastSentAt: record.lastSentAt };
    record.attempts += 1;
    record.lastSentAt = sentAt;
    record.status = "brokered";
    await this.persist(() => {
      record.attempts = previous.attempts;
      record.lastSentAt = previous.lastSentAt;
      record.status = "pending";
    });
  }

  async cancelInvalidMirrors(valid: (record: AlertRecord) => boolean): Promise<void> {
    const changed = this.list().filter((record) => record.deliveryMode === "mirror" && record.status === "pending" && !valid(record));
    if (!changed.length) return;
    for (const record of changed) record.status = "cancelled";
    await this.persist(() => {
      for (const record of changed) record.status = "pending";
    });
  }

  async acknowledge(id: string, ackedAt: number): Promise<AlertRecord | null> {
    const record = this.records.get(id);
    if (!record) return null;
    record.status = "acked";
    record.ackedAt = ackedAt;
    await this.persist();
    return record;
  }

  pendingForRetry(now: number): AlertRecord[] {
    const retryAfter = [0, 30_000, 60_000, 120_000, 300_000];
    return [...this.records.values()].filter((record) => {
      if (record.status !== "pending" || this.pendingWrites.has(record.id)) return false;
      if (now - record.createdAt > 24 * 60 * 60_000) return false;
      const delay = retryAfter[Math.min(record.attempts, retryAfter.length - 1)];
      return record.lastSentAt === null || now - record.lastSentAt >= delay;
    });
  }

  private pruneSettled(): void {
    const settled: AlertRecord[] = [];
    for (const record of this.records.values()) {
      if (record.status !== "pending") settled.push(record);
    }
    if (settled.length <= this.maxSettledRecords) return;
    settled.sort((a, b) => b.createdAt - a.createdAt);
    for (let i = this.maxSettledRecords; i < settled.length; i++) {
      this.records.delete(settled[i].id);
    }
  }

  private persist(onRollback?: () => void): Promise<void> {
    if (!this.activeFlush) {
      return this.startFlush(onRollback ? [onRollback] : []);
    }
    if (!this.queuedFlush) {
      let resolve!: () => void;
      let reject!: (error: unknown) => void;
      const promise = new Promise<void>((res, rej) => {
        resolve = res;
        reject = rej;
      });
      this.queuedFlush = { promise, resolve, reject, rollbacks: [] };
    }
    if (onRollback) this.queuedFlush.rollbacks.push(onRollback);
    return this.queuedFlush.promise;
  }

  private startFlush(rollbacks: Array<() => void>): Promise<void> {
    const run = this.flushOnce().catch((error) => {
      // Run all rollbacks for this failed flush synchronously before any queued flush snapshots state.
      for (let i = rollbacks.length - 1; i >= 0; i--) {
        try { rollbacks[i](); } catch {}
      }
      throw error;
    });
    this.activeFlush = run;
    const advance = () => {
      this.activeFlush = null;
      const next = this.queuedFlush;
      if (!next) return;
      this.queuedFlush = null;
      this.startFlush(next.rollbacks).then(next.resolve, next.reject);
    };
    run.then(advance, advance);
    return run;
  }

  private async flushOnce(): Promise<void> {
    this.pruneSettled();
    const snapshot = JSON.stringify(this.list());
    const tempPath = `${this.filePath}.tmp`;
    await this.writeSnapshot(tempPath, this.filePath, snapshot);
  }
}

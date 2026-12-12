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

export class AlertStore {
  private records = new Map<string, AlertRecord>();
  private activeFlush: Promise<void> | null = null;
  private queuedFlush: {
    promise: Promise<void>;
    resolve: () => void;
    reject: (error: unknown) => void;
  } | null = null;
  private pendingWrites = new Set<string>();

  constructor(private readonly filePath: string) {}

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
    try {
      await this.persist();
    } catch (error) {
      for (const record of records) this.records.delete(record.id);
      throw error;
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
    try { await this.persist(); }
    catch (error) {
      record.attempts = previous.attempts;
      record.lastSentAt = previous.lastSentAt;
      record.status = "pending";
      throw error;
    }
  }

  async cancelInvalidMirrors(valid: (record: AlertRecord) => boolean): Promise<void> {
    const changed = this.list().filter((record) => record.deliveryMode === "mirror" && record.status === "pending" && !valid(record));
    if (!changed.length) return;
    for (const record of changed) record.status = "cancelled";
    try { await this.persist(); }
    catch (error) { for (const record of changed) record.status = "pending"; throw error; }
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

  private persist(): Promise<void> {
    if (!this.activeFlush) {
      return this.startFlush();
    }
    if (!this.queuedFlush) {
      let resolve!: () => void;
      let reject!: (error: unknown) => void;
      const promise = new Promise<void>((res, rej) => {
        resolve = res;
        reject = rej;
      });
      this.queuedFlush = { promise, resolve, reject };
    }
    return this.queuedFlush.promise;
  }

  private startFlush(): Promise<void> {
    const run = this.flushOnce();
    this.activeFlush = run;
    const done = () => {
      queueMicrotask(() => {
        this.activeFlush = null;
        const next = this.queuedFlush;
        if (!next) return;
        this.queuedFlush = null;
        this.startFlush().then(next.resolve, next.reject);
      });
    };
    run.then(done, done);
    return run;
  }

  private async flushOnce(): Promise<void> {
    const snapshot = JSON.stringify(this.list());
    const tempPath = `${this.filePath}.tmp`;
    await writeFile(tempPath, snapshot, { encoding: "utf8", mode: 0o600 });
    await rename(tempPath, this.filePath);
  }
}

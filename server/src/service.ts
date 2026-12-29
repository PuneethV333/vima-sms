import { randomUUID } from 'crypto';
import type { AppConfig } from './config';
import { Batch, Device, Usage, type BatchDoc, type StudentEntry } from './models';
import { logger, maskPhone } from './logger';
import { formatSmsDate, istDateKey } from './time';
import { renderSms, smsParts } from './sms';
import type { BatchNotifier } from './fcm';
import type { ResultStatus, StudentStatus } from './types';

export class AppError extends Error {
  constructor(
    public readonly status: number,
    public readonly code: string,
    message: string,
  ) {
    super(message);
    this.name = 'AppError';
  }
}

const LOCK_MS = 10_000;
const LOCK_WAIT_MS = 5_000;

const sleep = (ms: number) => new Promise((resolve) => setTimeout(resolve, ms));

export interface StudentInput {
  studentId: string;
  contactNumber: string;
  name: string;
  class: string;
  section: string;
}

export interface StudentDto {
  studentId: string;
  contactNumber: string;
  name: string;
  class: string;
  section: string;
  smsSent: boolean;
  status: StudentStatus;
  attempts: number;
  error: string | null;
  sentAt: string | null;
  message: string | null;
  parts: number;
}

export interface ResultInput {
  studentId: string;
  status: ResultStatus;
  attempt: number;
  error?: string | null;
  sentAt?: string | null;
}

export type Counts = Record<StudentStatus, number> & { total: number };

export function emptyCounts(): Counts {
  return {
    total: 0,
    queued: 0,
    sending: 0,
    sent: 0,
    failed: 0,
    unknown: 0,
    to_call: 0,
    contacted: 0,
  };
}

export function countEntries(info: StudentEntry[]): Counts {
  const counts = emptyCounts();
  for (const entry of info) {
    counts.total += 1;
    counts[entry.status] += 1;
  }
  return counts;
}

function renderPreview(entry: StudentEntry, date: string, template: string): string | null {
  try {
    return renderSms(template, {
      name: entry.name,
      date: formatSmsDate(date),
      className: entry.class,
      section: entry.section,
    });
  } catch {
    return null;
  }
}

function toStudentDto(entry: StudentEntry, date: string, template: string): StudentDto {
  const message = renderPreview(entry, date, template);
  return {
    studentId: entry.studentId,
    contactNumber: entry.contactNumber,
    name: entry.name,
    class: entry.class,
    section: entry.section,
    // Invariant: smsSent is true only when status is sent.
    smsSent: entry.status === 'sent',
    status: entry.status,
    attempts: entry.attempts,
    error: entry.error ?? null,
    sentAt: entry.sentAt ? new Date(entry.sentAt).toISOString() : null,
    message,
    parts: message ? smsParts(message) : 1,
  };
}

export class VimaService {
  constructor(
    private readonly config: AppConfig,
    private readonly notifier: BatchNotifier,
  ) {}

  private async withDayLock<T>(date: string, fn: (usage: UsageLike) => Promise<T>): Promise<T> {
    const lockId = randomUUID();
    const deadline = Date.now() + LOCK_WAIT_MS;

    for (;;) {
      try {
        await Usage.updateOne(
          { date },
          { $setOnInsert: { date, parts: 0, lockedUntil: null, lockId: null } },
          { upsert: true },
        );
      } catch (err) {
        // Two first-time upserts can race on the unique date index; the winner
        // created the doc, so retrying the lock acquisition is enough.
        if ((err as { code?: number }).code !== 11000) throw err;
      }

      const now = new Date();
      const locked = await Usage.findOneAndUpdate(
        { date, $or: [{ lockedUntil: null }, { lockedUntil: { $lte: now } }] },
        { $set: { lockedUntil: new Date(now.getTime() + LOCK_MS), lockId } },
        { new: true },
      );

      if (locked) {
        try {
          return await fn({
            date,
            parts: locked.parts,
            _id: locked._id,
          });
        } finally {
          try {
            await Usage.updateOne(
              { date, lockId },
              { $set: { lockedUntil: null, lockId: null } },
            );
          } catch (err) {
            logger.error('Failed to release day lock', { date, error: String(err) });
          }
        }
      }

      if (Date.now() > deadline) {
        throw new AppError(503, 'day_busy', 'Another claim is in progress; retry shortly');
      }
      await sleep(15 + Math.floor(Math.random() * 25));
    }
  }

  private async sweepStale(date: string, now: Date = new Date()): Promise<number> {
    const cutoff = new Date(now.getTime() - this.config.staleSendingMinutes * 60_000);
    const res = await Batch.updateOne(
      { date },
      {
        $set: {
          'info.$[e].status': 'unknown',
          'info.$[e].smsSent': false,
          'info.$[e].error': 'May already be sent — check before retrying',
        },
      },
      {
        arrayFilters: [{ 'e.status': 'sending', 'e.claimedAt': { $lt: cutoff } }],
        timestamps: false,
      },
    );
    if (res.modifiedCount > 0) {
      logger.warn('Marked stale sending entries as unknown', {
        date,
        count: res.modifiedCount,
      });
    }
    return res.modifiedCount;
  }

  async upsertAbsentees(
    date: string,
    students: StudentInput[],
  ): Promise<{ date: string; added: number; existing: number; total: number; notified: number }> {
    const deduped = new Map<string, StudentInput>();
    for (const s of students) deduped.set(s.studentId, s);

    const { added, total } = await this.withDayLock(date, async (usage) => {
      // Ensure the batch exists. The lock makes this race-free for the day.
      const exists = await Batch.exists({ date });
      if (!exists) {
        try {
          await Batch.create({ date, autoStartedAt: null, info: [] });
        } catch (err) {
          if ((err as { code?: number }).code !== 11000) throw err;
        }
      }

      let addedCount = 0;
      for (const s of deduped.values()) {
        // Never touch an existing entry: its status/attempts/smsSent stay as-is.
        // New entries are appended atomically with $ne guard.
        const res = await Batch.updateOne(
          { date, 'info.studentId': { $ne: s.studentId } },
          {
            $push: {
              info: {
                studentId: s.studentId,
                contactNumber: s.contactNumber,
                name: s.name,
                class: s.class,
                section: s.section,
                smsSent: false,
                status: 'queued',
                attempts: 0,
                error: null,
                sentAt: null,
                parts: 0,
                claimedAt: null,
              },
            },
          },
          { timestamps: false },
        );
        addedCount += res.modifiedCount;
      }

      const total = await Batch.findOne({ date }, { 'info.studentId': 1 }).lean();
      logger.info('Batch upserted', {
        date,
        added: addedCount,
        existing: deduped.size - addedCount,
        partsUsed: usage.parts,
      });
      return { added: addedCount, total: total?.info.length ?? 0 };
    });

    let notified = 0;
    try {
      notified = await this.notifier.notifyBatchReady(date, total);
    } catch (err) {
      logger.error('FCM wake-up failed', { date, error: String(err) });
      throw new AppError(502, 'fcm_failed', 'Batch stored but phone wake-up failed; retry POST');
    }

    return { date, added, existing: deduped.size - added, total, notified };
  }

  async registerDevice(token: string, label?: string | null): Promise<{ token: string; updated: boolean }> {
    const existing = await Device.findOne({ token });
    await Device.updateOne(
      { token },
      { $set: { token, label: label ?? existing?.label ?? null, platform: 'android' } },
      { upsert: true },
    );
    logger.info('Device registered', { updated: Boolean(existing) });
    return { token: `…${token.slice(-6)}`, updated: Boolean(existing) };
  }

  async getToday(date: string = istDateKey()): Promise<Record<string, unknown>> {
    await this.sweepStale(date);
    const [batch, usage] = await Promise.all([
      Batch.findOne({ date }).lean(),
      Usage.findOne({ date }, { parts: 1 }).lean(),
    ]);
    const info = (batch?.info ?? []) as StudentEntry[];
    const used = usage?.parts ?? 0;
    return {
      date,
      batchExists: Boolean(batch),
      autoStartedAt: batch?.autoStartedAt ? new Date(batch.autoStartedAt).toISOString() : null,
      serverTime: new Date().toISOString(),
      config: {
        dailyLimit: this.config.smsDailyLimit,
        groupSize: this.config.smsGroupSize,
        groupGapSeconds: this.config.smsGroupGapSeconds,
        messageGapMs: this.config.smsMessageGapMs,
        staleSendingMinutes: this.config.staleSendingMinutes,
      },
      usage: {
        used,
        limit: this.config.smsDailyLimit,
        remaining: Math.max(0, this.config.smsDailyLimit - used),
      },
      counts: countEntries(info),
      students: info.map((e) => toStudentDto(e, date, this.config.smsTemplate)),
    };
  }

  async getSummary(date: string = istDateKey()): Promise<Record<string, unknown>> {
    await this.sweepStale(date);
    const [batch, usage] = await Promise.all([
      Batch.findOne({ date }).lean(),
      Usage.findOne({ date }, { parts: 1 }).lean(),
    ]);
    const info = (batch?.info ?? []) as StudentEntry[];
    const used = usage?.parts ?? 0;
    const counts = countEntries(info);
    return {
      date,
      exists: Boolean(batch),
      createdAt: batch?.createdAt ? new Date(batch.createdAt).toISOString() : null,
      autoStartedAt: batch?.autoStartedAt ? new Date(batch.autoStartedAt).toISOString() : null,
      claimed: used > 0 || Boolean(batch?.autoStartedAt),
      usage: { used, limit: this.config.smsDailyLimit },
      counts,
      serverTime: new Date().toISOString(),
    };
  }

  async claim(
    date: string,
    opts: { limit?: number; studentIds?: string[]; auto?: boolean },
  ): Promise<Record<string, unknown>> {
    const now = new Date();
    return this.withDayLock(date, async (usage) => {
      await this.sweepStale(date, now);

      const batch = await Batch.findOne({ date }).lean();
      if (!batch) throw new AppError(404, 'no_batch', 'No batch for this date');

      if (opts.auto) {
        if (batch.autoStartedAt) {
          throw new AppError(409, 'auto_already_started', 'Automatic run already started today');
        }
      }

      const groupSize = this.config.smsGroupSize;
      const requestedLimit = Math.max(1, Math.min(opts.limit ?? groupSize, groupSize));
      const info = batch.info as StudentEntry[];
      const byId = new Map(info.map((e) => [e.studentId, e]));

      type Candidate = {
        entry: StudentEntry;
        message: string;
        parts: number;
      };

      let eligibleEntries: StudentEntry[];
      const manualIds = opts.studentIds?.filter(Boolean) ?? [];
      if (manualIds.length > 0) {
        // Manual retry: only failed/unknown entries, and only when explicitly
        // requested. There is no code path that auto-selects these statuses.
        const seen = new Set<string>();
        eligibleEntries = [];
        for (const id of manualIds) {
          if (seen.has(id)) continue;
          seen.add(id);
          const entry = byId.get(id);
          if (entry && (entry.status === 'failed' || entry.status === 'unknown')) {
            eligibleEntries.push(entry);
          }
        }
      } else {
        eligibleEntries = info.filter((e) => e.status === 'queued');
      }

      const rendered: Candidate[] = [];
      for (const entry of eligibleEntries) {
        try {
          const message = renderSms(this.config.smsTemplate, {
            name: entry.name,
            date: formatSmsDate(date),
            className: entry.class,
            section: entry.section,
          });
          rendered.push({ entry, message, parts: smsParts(message) });
        } catch (err) {
          logger.warn('Could not render SMS for entry', {
            studentId: entry.studentId,
            error: err instanceof Error ? err.message : String(err),
          });
          // Rendering failure is permanent for this template; do not burn cap.
          await Batch.updateOne(
            { date },
            {
              $set: {
                'info.$[e].status': 'failed',
                'info.$[e].smsSent': false,
                'info.$[e].error': 'Message could not be rendered (template/length)',
              },
            },
            {
              arrayFilters: [
                {
                  'e.studentId': entry.studentId,
                  'e.status': entry.status,
                  'e.attempts': entry.attempts,
                },
              ],
              timestamps: false,
            },
          );
        }
      }

      const available = Math.max(0, this.config.smsDailyLimit - usage.parts);
      // Every message is single-part, so at most `available` entries fit.
      let capCount = 0;
      let capParts = 0;
      for (const cand of rendered) {
        if (capParts + cand.parts > available) break;
        capCount += 1;
        capParts += cand.parts;
      }
      const selected = rendered.slice(0, Math.min(requestedLimit, capCount));
      const overflow = rendered.slice(capCount); // over the daily cap

      const reservedParts = selected.reduce((sum, c) => sum + c.parts, 0);

      if (selected.length > 0) {
        // Reserve first: over-counting on a partial failure can only make the
        // cap stricter, never exceed it.
        const updatedUsage = await Usage.updateOne(
          { date, parts: { $lte: this.config.smsDailyLimit - reservedParts } },
          { $inc: { parts: reservedParts } },
          { timestamps: false },
        );
        if (updatedUsage.modifiedCount !== 1) {
          throw new AppError(409, 'cap_conflict', 'SMS cap changed concurrently; retry');
        }
      }

      const claimedStudents: Array<Record<string, unknown>> = [];
      for (const cand of selected) {
        const from = cand.entry;
        const attempt = from.attempts + 1;
        const res = await Batch.updateOne(
          { date },
          {
            $set: {
              'info.$[e].status': 'sending',
              'info.$[e].smsSent': false,
              'info.$[e].attempts': attempt,
              'info.$[e].error': null,
              'info.$[e].sentAt': null,
              'info.$[e].claimedAt': now,
              'info.$[e].parts': cand.parts,
            },
          },
          {
            arrayFilters: [
              {
                'e.studentId': from.studentId,
                'e.status': from.status,
                'e.attempts': from.attempts,
              },
            ],
            timestamps: false,
          },
        );
        if (res.modifiedCount === 1) {
          claimedStudents.push({
            studentId: from.studentId,
            contactNumber: from.contactNumber,
            name: from.name,
            class: from.class,
            section: from.section,
            message: cand.message,
            parts: cand.parts,
            attempt,
            status: 'sending',
          });
        }
      }

      for (const cand of overflow) {
        const from = cand.entry;
        await Batch.updateOne(
          { date },
          {
            $set: {
              'info.$[e].status': 'to_call',
              'info.$[e].smsSent': false,
              'info.$[e].error': 'Daily SMS limit reached — call the parent',
            },
          },
          {
            arrayFilters: [
              {
                'e.studentId': from.studentId,
                'e.status': from.status,
                'e.attempts': from.attempts,
              },
            ],
            timestamps: false,
          },
        );
      }

      let autoStartedAt: string | null = batch.autoStartedAt
        ? new Date(batch.autoStartedAt).toISOString()
        : null;
      if (opts.auto) {
        const started = await Batch.updateOne(
          { date, autoStartedAt: null },
          { $set: { autoStartedAt: now } },
          { timestamps: false },
        );
        if (started.modifiedCount !== 1) {
          throw new AppError(409, 'auto_already_started', 'Automatic run already started today');
        }
        autoStartedAt = now.toISOString();
      }

      const fresh = await Batch.findOne({ date }).lean();
      const freshInfo = (fresh?.info ?? []) as StudentEntry[];
      const counts = countEntries(freshInfo);
      const usedAfter = usage.parts + reservedParts;

      logger.info('Claim', {
        date,
        requested: opts.limit ?? groupSize,
        claimed: claimedStudents.length,
        overflow: overflow.length,
        used: usedAfter,
        limit: this.config.smsDailyLimit,
      });

      return {
        date,
        autoStartedAt,
        students: claimedStudents,
        usage: {
          used: usedAfter,
          limit: this.config.smsDailyLimit,
          remaining: Math.max(0, this.config.smsDailyLimit - usedAfter),
        },
        counts,
        remainingQueued: counts.queued,
        config: {
          groupSize,
          groupGapSeconds: this.config.smsGroupGapSeconds,
          messageGapMs: this.config.smsMessageGapMs,
        },
      };
    });
  }

  async postResults(
    date: string,
    results: ResultInput[],
  ): Promise<{ applied: number; ignored: number; results: Array<Record<string, unknown>> }> {
    const batchExists = await Batch.exists({ date });
    if (!batchExists) throw new AppError(404, 'no_batch', 'No batch for this date');

    const now = new Date();
    const outcomes: Array<Record<string, unknown>> = [];
    let applied = 0;
    let ignored = 0;

    for (const r of results) {
      const found = await Batch.findOne(
        { date, 'info.studentId': r.studentId },
        { info: { $elemMatch: { studentId: r.studentId } } },
      ).lean();
      const entry = (found?.info?.[0] ?? null) as StudentEntry | null;

      if (!entry) {
        ignored += 1;
        outcomes.push({ studentId: r.studentId, status: r.status, applied: false, reason: 'not_found' });
        continue;
      }

      // `sent` is final: no late failure/unknown can downgrade it.
      if (entry.status === 'sent') {
        ignored += 1;
        outcomes.push({
          studentId: r.studentId,
          status: r.status,
          applied: false,
          reason: r.status === 'sent' ? 'duplicate' : 'already_sent',
        });
        continue;
      }

      const canApply =
        (entry.status === 'sending' || entry.status === 'unknown') &&
        entry.attempts === r.attempt;
      if (!canApply) {
        ignored += 1;
        outcomes.push({
          studentId: r.studentId,
          status: r.status,
          applied: false,
          reason: entry.attempts !== r.attempt ? 'stale_attempt' : 'status_not_pending',
        });
        continue;
      }

      const sentAt = r.status === 'sent' ? (r.sentAt ? new Date(r.sentAt) : now) : null;
      const error =
        r.status === 'sent'
          ? null
          : r.status === 'failed'
            ? (r.error ?? 'SMS failed')
            : (r.error ?? 'May already be sent — check before retrying');

      const res = await Batch.updateOne(
        { date },
        {
          $set: {
            'info.$[e].status': r.status,
            'info.$[e].smsSent': r.status === 'sent',
            'info.$[e].sentAt': sentAt,
            'info.$[e].error': error,
          },
        },
        {
          arrayFilters: [
            {
              'e.studentId': r.studentId,
              'e.attempts': r.attempt,
              'e.status': { $in: ['sending', 'unknown'] },
            },
          ],
          timestamps: false,
        },
      );

      if (res.modifiedCount === 1) {
        applied += 1;
        outcomes.push({ studentId: r.studentId, status: r.status, applied: true });
      } else {
        ignored += 1;
        outcomes.push({ studentId: r.studentId, status: r.status, applied: false, reason: 'raced' });
      }
    }

    logger.info('Results processed', { date, applied, ignored });
    return { applied, ignored, results: outcomes };
  }

  async markContacted(
    date: string,
    studentId: string,
  ): Promise<StudentDto> {
    const found = await Batch.findOne(
      { date, 'info.studentId': studentId },
      { info: { $elemMatch: { studentId } } },
    ).lean();
    const entry = (found?.info?.[0] ?? null) as StudentEntry | null;
    if (!entry) throw new AppError(404, 'student_not_found', 'Student not found in today’s batch');
    if (entry.status === 'sending') {
      throw new AppError(409, 'sending', 'Student is currently being sent an SMS');
    }
    if (entry.status === 'sent') {
      throw new AppError(409, 'already_sent', 'SMS was already sent to this parent');
    }
    if (entry.status === 'contacted') {
      return toStudentDto({ ...entry, smsSent: false }, date, this.config.smsTemplate);
    }

    const res = await Batch.findOneAndUpdate(
      {
        date,
        info: {
          $elemMatch: {
            studentId,
            status: { $in: ['queued', 'failed', 'unknown', 'to_call'] },
          },
        },
      },
      {
        $set: {
          'info.$.status': 'contacted',
          'info.$.smsSent': false,
          'info.$.error': null,
          'info.$.sentAt': null,
        },
      },
      { new: true, timestamps: false },
    ).lean();

    const updated = (res?.info ?? []).find((e) => e.studentId === studentId);
    if (!updated) {
      throw new AppError(409, 'conflict', 'Status changed concurrently; refresh and retry');
    }
    return toStudentDto(updated as StudentEntry, date, this.config.smsTemplate);
  }
}

interface UsageLike {
  _id: unknown;
  date: string;
  parts: number;
}

export function logMaskedContact(studentId: string, phone: string): void {
  logger.info('Contact', { studentId, phone: maskPhone(phone) });
}

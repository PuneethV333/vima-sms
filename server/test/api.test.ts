import mongoose from 'mongoose';
import { MongoMemoryServer } from 'mongodb-memory-server';
import request from 'supertest';
import type { Express } from 'express';
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it } from 'vitest';
import { createApp } from '../src/app';
import { loadConfig, type AppConfig } from '../src/config';
import { Batch, Device, Usage, ensureIndexes } from '../src/models';
import { istDateKey } from '../src/time';
import { gsm7Septets, renderSms, validateTemplate } from '../src/sms';
import { maskPhone } from '../src/logger';
import type { BatchNotifier } from '../src/fcm';

const NNPU_KEY = 'nnpu-test-key-0123456789';
const DEVICE_KEY = 'device-test-key-0123456789';

function makeConfig(overrides: Partial<AppConfig> = {}): AppConfig {
  const base = loadConfig({
    NODE_ENV: 'test',
    MONGODB_URI: 'mongodb://127.0.0.1/unused',
    NNPU_API_KEY: NNPU_KEY,
    DEVICE_API_KEY: DEVICE_KEY,
  });
  return { ...base, ...overrides };
}

function student(i: number) {
  return {
    studentId: `stu-${String(i).padStart(3, '0')}`,
    contactNumber: `+9198765${String(10000 + i).slice(-5)}`,
    name: `Student ${i}`,
    class: 'II PUC',
    section: 'Commerce A',
  };
}

let mongo: MongoMemoryServer;
let notifier: { calls: Array<{ date: string; total: number }>; notifyBatchReady: BatchNotifier['notifyBatchReady'] };

beforeAll(async () => {
  mongo = await MongoMemoryServer.create();
  await mongoose.connect(mongo.getUri());
  await ensureIndexes();
});

afterAll(async () => {
  await mongoose.disconnect();
  await mongo.stop();
});

beforeEach(() => {
  notifier = {
    calls: [],
    notifyBatchReady: async (date, total) => {
      notifier.calls.push({ date, total });
      return 1;
    },
  };
});

afterEach(async () => {
  await Promise.all([Batch.deleteMany({}), Usage.deleteMany({}), Device.deleteMany({})]);
});

function appWith(overrides: Partial<AppConfig> = {}): { app: Express; config: AppConfig } {
  const config = makeConfig(overrides);
  return { app: createApp(config, { notifier }).app, config };
}

function postAbsentees(app: Express, students: ReturnType<typeof student>[], date = istDateKey()) {
  return request(app)
    .post('/api/absentees')
    .set('x-api-key', NNPU_KEY)
    .send({ date, students });
}

describe('security and auth', () => {
  it('rejects missing or wrong API keys, and separates nnpu/device keys', async () => {
    const { app } = appWith();
    await request(app).get('/api/batches/today').expect(401);
    await request(app).get('/api/batches/today').set('x-api-key', NNPU_KEY).expect(401);
    await request(app)
      .post('/api/absentees')
      .set('x-api-key', DEVICE_KEY)
      .send({ date: istDateKey(), students: [] })
      .expect(401);
    await request(app)
      .post('/api/device')
      .set('x-api-key', NNPU_KEY)
      .send({ token: 'fcm-token-abcdefghij' })
      .expect(401);
  });

  it('refuses plain HTTP when httpsOnly is enabled', async () => {
    const { app } = appWith({ httpsOnly: true });
    await request(app)
      .get('/api/health')
      .expect(426);
    await request(app)
      .get('/api/health')
      .set('x-forwarded-proto', 'https')
      .expect(200);
  });

  it('refuses a daily limit of 100 or more', () => {
    expect(() =>
      loadConfig({
        NODE_ENV: 'test',
        NNPU_API_KEY: NNPU_KEY,
        DEVICE_API_KEY: DEVICE_KEY,
        SMS_DAILY_LIMIT: '100',
      }),
    ).toThrow(/Invalid environment|below 100/);
    expect(
      loadConfig({
        NODE_ENV: 'test',
        NNPU_API_KEY: NNPU_KEY,
        DEVICE_API_KEY: DEVICE_KEY,
        SMS_DAILY_LIMIT: '95',
      }).smsDailyLimit,
    ).toBe(95);
  });

  it('registers the FCM token idempotently and masks phone numbers in logs', async () => {
    const { app } = appWith();
    await request(app)
      .post('/api/device')
      .set('x-api-key', DEVICE_KEY)
      .send({ token: 'fcm-token-abcdefghij', label: 'College phone' })
      .expect(200);
    await request(app)
      .post('/api/device')
      .set('x-api-key', DEVICE_KEY)
      .send({ token: 'fcm-token-abcdefghij' })
      .expect(200);
    expect(await Device.countDocuments()).toBe(1);
    expect(maskPhone('+919876543210')).not.toContain('9876543210');
    expect(maskPhone('+919876543210')).toMatch(/3210$/);
  });
});

describe('absentees idempotency', () => {
  it('upserts by date+studentId and never resets an existing status', async () => {
    const { app } = appWith({ smsDailyLimit: 20 });
    const date = istDateKey();
    const students = [student(1), student(2)];

    const first = await postAbsentees(app, students, date).expect(200);
    expect(first.body).toMatchObject({ added: 2, existing: 0, total: 2, notified: 1 });
    expect(notifier.calls).toEqual([{ date, total: 2 }]);

    // Claim and send one entry so it becomes `sent`.
    const claim = await request(app)
      .post('/api/batches/today/claim')
      .set('x-api-key', DEVICE_KEY)
      .send({ limit: 20 })
      .expect(200);
    const claimed = claim.body.students.find(
      (s: { studentId: string }) => s.studentId === 'stu-001',
    );
    expect(claimed.attempt).toBe(1);
    await request(app)
      .post('/api/results')
      .set('x-api-key', DEVICE_KEY)
      .send({
        date,
        results: [{ studentId: 'stu-001', status: 'sent', attempt: 1 }],
      })
      .expect(200);

    // nnpu retries the same POST (maybe cold start) with changed details.
    const retry = await postAbsentees(
      app,
      [
        { ...student(1), name: 'Changed Name' },
        student(2),
        student(3),
      ],
      date,
    ).expect(200);
    expect(retry.body).toMatchObject({ added: 1, existing: 2, total: 3 });

    const today = await request(app)
      .get('/api/batches/today')
      .set('x-api-key', DEVICE_KEY)
      .expect(200);
    const sent = today.body.students.find((s: { studentId: string }) => s.studentId === 'stu-001');
    expect(sent.status).toBe('sent');
    expect(sent.smsSent).toBe(true);
    expect(sent.name).toBe('Student 1');
    expect(today.body.students).toHaveLength(3);
    expect(today.body.counts).toMatchObject({ queued: 1, sending: 1, sent: 1, total: 3 });
  });
});

describe('daily SMS cap and atomic claims', () => {
  it('caps SMS parts per day and marks overflow entries to_call', async () => {
    const { app } = appWith({ smsDailyLimit: 10, smsGroupSize: 20 });
    const date = istDateKey();
    const students = Array.from({ length: 30 }, (_, i) => student(i + 1));
    await postAbsentees(app, students, date).expect(200);

    const claim = await request(app)
      .post('/api/batches/today/claim')
      .set('x-api-key', DEVICE_KEY)
      .send({ limit: 20 })
      .expect(200);
    expect(claim.body.students).toHaveLength(10);
    expect(claim.body.usage).toEqual({ used: 10, limit: 10, remaining: 0 });
    expect(claim.body.counts).toMatchObject({ sending: 10, queued: 0, to_call: 20 });

    const second = await request(app)
      .post('/api/batches/today/claim')
      .set('x-api-key', DEVICE_KEY)
      .send({ limit: 20 })
      .expect(200);
    expect(second.body.students).toHaveLength(0);
    expect(second.body.usage.used).toBe(10);

    const usage = await Usage.findOne({ date }).lean();
    expect(usage?.parts).toBe(10);
  });

  it('marks only the over-cap remainder to_call and keeps under-cap entries queued', async () => {
    const { app } = appWith({ smsDailyLimit: 95, smsGroupSize: 20 });
    const date = istDateKey();
    const students = Array.from({ length: 142 }, (_, i) => student(i + 1));
    await postAbsentees(app, students, date).expect(200);

    const claim = await request(app)
      .post('/api/batches/today/claim')
      .set('x-api-key', DEVICE_KEY)
      .send({ limit: 20 })
      .expect(200);
    expect(claim.body.students).toHaveLength(20);
    expect(claim.body.counts).toMatchObject({
      total: 142,
      sending: 20,
      queued: 75,
      to_call: 47,
    });
  });

  it('counts retries against the same daily cap', async () => {
    const { app } = appWith({ smsDailyLimit: 2, smsGroupSize: 20 });
    const date = istDateKey();
    await postAbsentees(app, [student(1), student(2)], date).expect(200);

    const claim1 = await request(app)
      .post('/api/batches/today/claim')
      .set('x-api-key', DEVICE_KEY)
      .send({ limit: 20 })
      .expect(200);
    expect(claim1.body.students).toHaveLength(2);
    expect(claim1.body.usage.used).toBe(2);

    await request(app)
      .post('/api/results')
      .set('x-api-key', DEVICE_KEY)
      .send({
        date,
        results: [
          { studentId: 'stu-001', status: 'failed', attempt: 1, error: 'Carrier rejected' },
          { studentId: 'stu-002', status: 'sent', attempt: 1 },
        ],
      })
      .expect(200);

    // Manual retry is blocked by the cap: it becomes to_call, no extra SMS part.
    const retry = await request(app)
      .post('/api/batches/today/claim')
      .set('x-api-key', DEVICE_KEY)
      .send({ studentIds: ['stu-001'] })
      .expect(200);
    expect(retry.body.students).toHaveLength(0);
    expect(retry.body.usage.used).toBe(2);

    const today = await request(app)
      .get('/api/batches/today')
      .set('x-api-key', DEVICE_KEY)
      .expect(200);
    const entry = today.body.students.find((s: { studentId: string }) => s.studentId === 'stu-001');
    expect(entry.status).toBe('to_call');
    expect(entry.attempts).toBe(1);
  });

  it('handles concurrent claims without double-claiming or exceeding the cap', async () => {
    const { app } = appWith({ smsDailyLimit: 95, smsGroupSize: 20 });
    const date = istDateKey();
    const students = Array.from({ length: 300 }, (_, i) => student(i + 1));
    await postAbsentees(app, students, date).expect(200);

    const responses = await Promise.all(
      Array.from({ length: 12 }, () =>
        request(app)
          .post('/api/batches/today/claim')
          .set('x-api-key', DEVICE_KEY)
          .send({ limit: 20 }),
      ),
    );
    for (const res of responses) expect(res.status).toBe(200);

    const ids = responses.flatMap((r) =>
      (r.body.students as Array<{ studentId: string }>).map((s) => s.studentId),
    );
    expect(ids).toHaveLength(95);
    expect(new Set(ids).size).toBe(95);

    const usage = await Usage.findOne({ date }).lean();
    expect(usage?.parts).toBe(95);

    const today = await request(app)
      .get('/api/batches/today')
      .set('x-api-key', DEVICE_KEY)
      .expect(200);
    expect(today.body.counts).toMatchObject({ sending: 95, queued: 0, to_call: 205 });
    expect(today.body.usage).toEqual({ used: 95, limit: 95, remaining: 0 });
  });

  it('serializes concurrent absentees and claim operations on the same day', async () => {
    const { app } = appWith({ smsDailyLimit: 95, smsGroupSize: 20 });
    const date = istDateKey();
    const [p1, p2] = await Promise.all([
      postAbsentees(app, [student(1), student(2)], date),
      postAbsentees(app, [student(2), student(3)], date),
    ]);
    expect(p1.status).toBe(200);
    expect(p2.status).toBe(200);
    expect(await Batch.countDocuments({ date })).toBe(1);
    const batch = await Batch.findOne({ date }).lean();
    expect(batch?.info).toHaveLength(3);
  });
});

describe('results: idempotent and no automatic retry', () => {
  it('applies results idempotently and never downgrades sent', async () => {
    const { app } = appWith({ smsDailyLimit: 10 });
    const date = istDateKey();
    await postAbsentees(app, [student(1), student(2)], date).expect(200);
    await request(app)
      .post('/api/batches/today/claim')
      .set('x-api-key', DEVICE_KEY)
      .send({ limit: 20 })
      .expect(200);

    const upload = {
      date,
      results: [
        { studentId: 'stu-001', status: 'sent', attempt: 1 },
        { studentId: 'stu-002', status: 'failed', attempt: 1, error: 'Carrier rejected' },
      ],
    };
    const first = await request(app)
      .post('/api/results')
      .set('x-api-key', DEVICE_KEY)
      .send(upload)
      .expect(200);
    expect(first.body.applied).toBe(2);

    // Exact duplicate upload (phone retried after a dropped response).
    const dup = await request(app)
      .post('/api/results')
      .set('x-api-key', DEVICE_KEY)
      .send(upload)
      .expect(200);
    expect(dup.body.applied).toBe(0);
    expect(dup.body.ignored).toBe(2);

    // A late failure for an already-sent entry must not downgrade it.
    const downgrade = await request(app)
      .post('/api/results')
      .set('x-api-key', DEVICE_KEY)
      .send({
        date,
        results: [{ studentId: 'stu-001', status: 'failed', attempt: 1, error: 'late' }],
      })
      .expect(200);
    expect(downgrade.body.applied).toBe(0);

    // A stale attempt result is ignored.
    const stale = await request(app)
      .post('/api/results')
      .set('x-api-key', DEVICE_KEY)
      .send({
        date,
        results: [{ studentId: 'stu-002', status: 'sent', attempt: 99 }],
      })
      .expect(200);
    expect(stale.body.applied).toBe(0);

    const today = await request(app)
      .get('/api/batches/today')
      .set('x-api-key', DEVICE_KEY)
      .expect(200);
    const one = today.body.students.find((s: { studentId: string }) => s.studentId === 'stu-001');
    const two = today.body.students.find((s: { studentId: string }) => s.studentId === 'stu-002');
    expect(one).toMatchObject({ status: 'sent', smsSent: true, attempts: 1 });
    expect(one.sentAt).toBeTruthy();
    expect(two).toMatchObject({ status: 'failed', smsSent: false, error: 'Carrier rejected' });
  });

  it('never claims failed entries automatically; only an explicit studentIds retry', async () => {
    const { app } = appWith({ smsDailyLimit: 10 });
    const date = istDateKey();
    await postAbsentees(app, [student(1), student(2)], date).expect(200);
    await request(app)
      .post('/api/batches/today/claim')
      .set('x-api-key', DEVICE_KEY)
      .send({ limit: 20 })
      .expect(200);
    await request(app)
      .post('/api/results')
      .set('x-api-key', DEVICE_KEY)
      .send({
        date,
        results: [
          { studentId: 'stu-001', status: 'failed', attempt: 1, error: 'Carrier rejected' },
          { studentId: 'stu-002', status: 'failed', attempt: 1, error: 'Carrier rejected' },
        ],
      })
      .expect(200);

    // No automatic retry: a normal claim only picks `queued`.
    for (let i = 0; i < 3; i += 1) {
      const auto = await request(app)
        .post('/api/batches/today/claim')
        .set('x-api-key', DEVICE_KEY)
        .send({ limit: 20 })
        .expect(200);
      expect(auto.body.students).toHaveLength(0);
    }

    let today = await request(app)
      .get('/api/batches/today')
      .set('x-api-key', DEVICE_KEY)
      .expect(200);
    expect(today.body.counts).toMatchObject({ failed: 2, sending: 0 });
    expect(today.body.students.every((s: { attempts: number }) => s.attempts === 1)).toBe(true);

    // Explicit manual retry works, attempts increments, and is a new attempt.
    const retry = await request(app)
      .post('/api/batches/today/claim')
      .set('x-api-key', DEVICE_KEY)
      .send({ studentIds: ['stu-001', 'stu-002'] })
      .expect(200);
    expect(retry.body.students).toHaveLength(2);
    expect(retry.body.students.map((s: { attempt: number }) => s.attempt)).toEqual([2, 2]);

    // Result with old attempt number is ignored; new attempt applies.
    const oldAttempt = await request(app)
      .post('/api/results')
      .set('x-api-key', DEVICE_KEY)
      .send({
        date,
        results: [{ studentId: 'stu-001', status: 'sent', attempt: 1 }],
      })
      .expect(200);
    expect(oldAttempt.body.applied).toBe(0);

    const newAttempt = await request(app)
      .post('/api/results')
      .set('x-api-key', DEVICE_KEY)
      .send({
        date,
        results: [{ studentId: 'stu-001', status: 'sent', attempt: 2 }],
      })
      .expect(200);
    expect(newAttempt.body.applied).toBe(1);

    today = await request(app)
      .get('/api/batches/today')
      .set('x-api-key', DEVICE_KEY)
      .expect(200);
    const sent = today.body.students.find((s: { studentId: string }) => s.studentId === 'stu-001');
    expect(sent).toMatchObject({ status: 'sent', smsSent: true, attempts: 2 });
  });

  it('turns entries stuck in sending for 10 minutes into unknown, and requires a tap to retry', async () => {
    const { app } = appWith({ smsDailyLimit: 10 });
    const date = istDateKey();
    await postAbsentees(app, [student(1)], date).expect(200);
    await request(app)
      .post('/api/batches/today/claim')
      .set('x-api-key', DEVICE_KEY)
      .send({ limit: 20 })
      .expect(200);

    // Simulate the phone dying mid-send more than 10 minutes ago.
    const old = new Date(Date.now() - 11 * 60_000);
    await Batch.updateOne(
      { date, 'info.studentId': 'stu-001' },
      { $set: { 'info.$.claimedAt': old } },
    );

    const today = await request(app)
      .get('/api/batches/today')
      .set('x-api-key', DEVICE_KEY)
      .expect(200);
    const entry = today.body.students[0];
    expect(entry.status).toBe('unknown');
    expect(entry.smsSent).toBe(false);
    expect(entry.error).toMatch(/may already be sent/i);

    // Still no automatic retry of unknown.
    const auto = await request(app)
      .post('/api/batches/today/claim')
      .set('x-api-key', DEVICE_KEY)
      .send({ limit: 20 })
      .expect(200);
    expect(auto.body.students).toHaveLength(0);

    // Explicit retry consumes another SMS part.
    const manual = await request(app)
      .post('/api/batches/today/claim')
      .set('x-api-key', DEVICE_KEY)
      .send({ studentIds: ['stu-001'] })
      .expect(200);
    expect(manual.body.students).toHaveLength(1);
    expect(manual.body.students[0].attempt).toBe(2);
    expect(manual.body.usage.used).toBe(2);
  });

  it('auto-start runs once per day; later auto claims are rejected', async () => {
    const { app } = appWith({ smsDailyLimit: 10 });
    const date = istDateKey();
    await postAbsentees(app, [student(1), student(2)], date).expect(200);

    const first = await request(app)
      .post('/api/batches/today/claim')
      .set('x-api-key', DEVICE_KEY)
      .send({ limit: 1, auto: true })
      .expect(200);
    expect(first.body.autoStartedAt).toBeTruthy();

    const second = await request(app)
      .post('/api/batches/today/claim')
      .set('x-api-key', DEVICE_KEY)
      .send({ limit: 1, auto: true })
      .expect(409);
    expect(second.body.error).toBe('auto_already_started');

    // A manual (tap-driven) continuation is still allowed.
    const manual = await request(app)
      .post('/api/batches/today/claim')
      .set('x-api-key', DEVICE_KEY)
      .send({ limit: 1 })
      .expect(200);
    expect(manual.body.students).toHaveLength(1);
  });
});

describe('student actions, summary and SMS rendering', () => {
  it('marks a student contacted', async () => {
    const { app } = appWith({ smsDailyLimit: 1 });
    const date = istDateKey();
    await postAbsentees(app, [student(1), student(2)], date).expect(200);
    await request(app)
      .post('/api/batches/today/claim')
      .set('x-api-key', DEVICE_KEY)
      .send({ limit: 20 })
      .expect(200);

    const today = await request(app)
      .get('/api/batches/today')
      .set('x-api-key', DEVICE_KEY)
      .expect(200);
    const toCall = today.body.students.find((s: { status: string }) => s.status === 'to_call');
    expect(toCall).toBeTruthy();

    const res = await request(app)
      .patch(`/api/students/${toCall.studentId}`)
      .set('x-api-key', DEVICE_KEY)
      .send({})
      .expect(200);
    expect(res.body).toMatchObject({ studentId: toCall.studentId, status: 'contacted', smsSent: false });

    // Summary endpoint (nnpu key) exposes no phone numbers.
    const summary = await request(app)
      .get('/api/batches/today/summary')
      .set('x-api-key', NNPU_KEY)
      .expect(200);
    expect(summary.body.claimed).toBe(true);
    expect(summary.body.counts).toMatchObject({ contacted: 1, to_call: 0 });
    expect(JSON.stringify(summary.body)).not.toContain('98765');
  });

  it('renders a single under-160 GSM-7 part and validates the template', () => {
    validateTemplate('Dear parent, {name} was absent on {date}. Please contact the college. - NNPU');
    const msg = renderSms(
      'Dear parent, {name} was absent on {date}. Please contact the college. - NNPU',
      { name: 'Student F', date: '29 Dec', className: 'II PUC', section: 'Commerce A' },
    );
    expect(gsm7Septets(msg)).not.toBeNull();
    expect(gsm7Septets(msg)!).toBeLessThan(160);
    expect(msg).toContain('Student F');
    expect(msg).toContain('29 Dec');
    expect(() => validateTemplate('X'.repeat(161))).toThrow(/<= 160/);
    expect(() => validateTemplate('こんにちは {name}')).toThrow(/GSM-7/);
  });
});

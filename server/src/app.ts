import { timingSafeEqual } from 'crypto';
import express, { type NextFunction, type Request, type Response } from 'express';
import { ZodError, z } from 'zod';
import type { AppConfig } from './config';
import { logger } from './logger';
import { createNotifier, type BatchNotifier } from './fcm';
import { AppError, VimaService } from './service';
import { isValidDateKey, istDateKey } from './time';

const dateKeySchema = z
  .string()
  .regex(/^\d{4}-\d{2}-\d{2}$/, 'Expected YYYY-MM-DD')
  .refine(isValidDateKey, 'Not a real calendar date');

const phoneSchema = z
  .string()
  .transform((v) => v.replace(/[\s-]/g, ''))
  .refine((v) => /^\+?[0-9]{10,15}$/.test(v), 'Invalid contact number');

const studentInputSchema = z
  .object({
    studentId: z.string().min(1).max(120),
    contactNumber: phoneSchema,
    name: z.string().min(1).max(120),
    class: z.string().min(1).max(80),
    section: z.string().min(1).max(80),
  })
  .strict();

const absenteesSchema = z
  .object({
    date: dateKeySchema.optional(),
    students: z.array(studentInputSchema).max(5000),
  })
  .strict();

const deviceSchema = z
  .object({
    token: z.string().min(10).max(4096),
    label: z.string().max(120).nullish(),
  })
  .strict();

const claimSchema = z
  .object({
    limit: z.number().int().min(1).max(20).optional(),
    studentIds: z.array(z.string().min(1).max(120)).max(500).optional(),
    auto: z.boolean().optional(),
  })
  .strict();

const resultSchema = z
  .object({
    studentId: z.string().min(1).max(120),
    status: z.enum(['sent', 'failed', 'unknown']),
    attempt: z.number().int().min(1),
    error: z.string().max(500).nullish(),
    sentAt: z.string().datetime({ offset: true }).nullish(),
  })
  .strict();

const resultsSchema = z
  .object({
    date: dateKeySchema.optional(),
    results: z.array(resultSchema).min(1).max(500),
  })
  .strict();

const todayQuerySchema = z.object({ date: dateKeySchema.optional() }).strict();

function safeEqual(a: string, b: string): boolean {
  const ab = Buffer.from(a);
  const bb = Buffer.from(b);
  if (ab.length !== bb.length) {
    // Still do a comparison of equal length buffers to avoid a trivial timing
    // side-channel on key length.
    timingSafeEqual(ab, ab);
    return false;
  }
  return timingSafeEqual(ab, bb);
}

type Handler = (req: Request, res: Response, next: NextFunction) => Promise<unknown> | unknown;
const asyncHandler =
  (fn: Handler) =>
  (req: Request, res: Response, next: NextFunction): void => {
    void Promise.resolve(fn(req, res, next)).catch(next);
  };

export interface AppDeps {
  notifier?: BatchNotifier;
}

export function createApp(
  config: AppConfig,
  deps: AppDeps = {},
): { app: express.Express; service: VimaService } {
  const notifier = deps.notifier ?? createNotifier(config);
  const service = new VimaService(config, notifier);
  const app = express();

  app.disable('x-powered-by');
  app.set('trust proxy', config.trustProxy);

  // HTTPS only (behind Render/VM proxies req.secure honours X-Forwarded-Proto).
  app.use((req, res, next) => {
    if (config.httpsOnly && !req.secure) {
      res.status(426).json({ error: 'https_required', message: 'HTTPS is required' });
      return;
    }
    next();
  });

  app.use((req, res, next) => {
    const started = Date.now();
    res.on('finish', () => {
      // Log only method/path/status/duration: never bodies or query strings
      // that could carry phone numbers.
      logger.info('request', {
        method: req.method,
        path: req.path,
        status: res.statusCode,
        ms: Date.now() - started,
      });
    });
    next();
  });

  app.use(express.json({ limit: '256kb' }));

  const requireKey = (expected: string, role: string) =>
    (req: Request, res: Response, next: NextFunction): void => {
      const provided = req.header('x-api-key') ?? '';
      if (!provided || !safeEqual(provided, expected)) {
        logger.warn('Rejected request: bad API key', { role, path: req.path });
        res.status(401).json({ error: 'unauthorized', message: 'Invalid API key' });
        return;
      }
      next();
    };

  const nnpuAuth = requireKey(config.nnpuApiKey, 'nnpu');
  const deviceAuth = requireKey(config.deviceApiKey, 'device');

  app.get('/api/health', (_req, res) => {
    res.json({ ok: true, time: new Date().toISOString() });
  });

  app.post(
    '/api/absentees',
    nnpuAuth,
    asyncHandler(async (req, res) => {
      const body = absenteesSchema.parse(req.body);
      const date = body.date ?? istDateKey();
      const result = await service.upsertAbsentees(date, body.students);
      res.json(result);
    }),
  );

  app.post(
    '/api/device',
    deviceAuth,
    asyncHandler(async (req, res) => {
      const body = deviceSchema.parse(req.body);
      res.json(await service.registerDevice(body.token, body.label ?? null));
    }),
  );

  app.get(
    '/api/batches/today',
    deviceAuth,
    asyncHandler(async (req, res) => {
      const query = todayQuerySchema.parse(req.query);
      res.json(await service.getToday(query.date));
    }),
  );

  app.get(
    '/api/batches/today/summary',
    nnpuAuth,
    asyncHandler(async (req, res) => {
      const query = todayQuerySchema.parse(req.query);
      res.json(await service.getSummary(query.date));
    }),
  );

  app.post(
    '/api/batches/today/claim',
    deviceAuth,
    asyncHandler(async (req, res) => {
      const body = claimSchema.parse(req.body ?? {});
      const result = await service.claim(istDateKey(), {
        limit: body.limit,
        studentIds: body.studentIds,
        auto: body.auto,
      });
      res.json(result);
    }),
  );

  app.post(
    '/api/results',
    deviceAuth,
    asyncHandler(async (req, res) => {
      const body = resultsSchema.parse(req.body);
      const date = body.date ?? istDateKey();
      res.json(await service.postResults(date, body.results));
    }),
  );

  app.patch(
    '/api/students/:studentId',
    deviceAuth,
    asyncHandler(async (req, res) => {
      const { studentId } = z
        .object({ studentId: z.string().min(1).max(120) })
        .parse(req.params);
      res.json(await service.markContacted(istDateKey(), studentId));
    }),
  );

  app.use((_req, res) => {
    res.status(404).json({ error: 'not_found' });
  });

  app.use((err: unknown, _req: Request, res: Response, _next: NextFunction) => {
    if (err instanceof ZodError) {
      res.status(400).json({
        error: 'validation_error',
        issues: err.issues.map((i) => ({ path: i.path.join('.'), message: i.message })),
      });
      return;
    }
    if (err instanceof AppError) {
      res.status(err.status).json({ error: err.code, message: err.message });
      return;
    }
    if (err instanceof SyntaxError) {
      res.status(400).json({ error: 'invalid_json' });
      return;
    }
    logger.error('Unhandled request error', {
      error: err instanceof Error ? err.message : String(err),
    });
    res.status(500).json({ error: 'internal_error' });
  });

  return { app, service };
}

import { cert, getApps, initializeApp, type App } from 'firebase-admin/app';
import { getMessaging } from 'firebase-admin/messaging';
import type { AppConfig } from './config';
import { Device } from './models';
import { logger } from './logger';

export interface BatchNotifier {
  notifyBatchReady(date: string, total: number): Promise<number>;
}

const INVALID_TOKEN_CODES = new Set([
  'messaging/registration-token-not-registered',
  'messaging/invalid-registration-token',
]);

export class FcmNotifier implements BatchNotifier {
  private app: App | null = null;

  constructor(private readonly config: AppConfig) {
    if (!config.firebase) return;
    try {
      const existing = getApps()[0];
      if (existing) {
        this.app = existing;
      } else {
        const fb = config.firebase;
        if (fb.serviceAccountJson) {
          const parsed = JSON.parse(fb.serviceAccountJson) as Record<string, string>;
          this.app = initializeApp({
            credential: cert({
              projectId: parsed['project_id'],
              clientEmail: parsed['client_email'],
              privateKey: parsed['private_key']?.replace(/\\n/g, '\n'),
            }),
          });
        } else {
          this.app = initializeApp({
            credential: cert({
              projectId: fb.projectId,
              clientEmail: fb.clientEmail,
              privateKey: fb.privateKey,
            }),
          });
        }
      }
    } catch (err) {
      logger.error('Firebase initialization failed', { error: String(err) });
      this.app = null;
    }
  }

  async notifyBatchReady(date: string, total: number): Promise<number> {
    const devices = await Device.find({}, { token: 1 }).lean();
    if (devices.length === 0) {
      logger.warn('No phone registered; skipping FCM wake-up', { date });
      return 0;
    }
    if (!this.app) {
      logger.warn('Firebase not configured; skipping FCM wake-up', { date });
      return 0;
    }

    const tokens = devices.map((d) => d.token);
    const response = await getMessaging(this.app).sendEachForMulticast({
      tokens,
      data: { type: 'batch_ready', date, total: String(total) },
      android: { priority: 'high', ttl: 60 * 60 * 1000 },
    });

    const invalid: string[] = [];
    response.responses.forEach((r, i) => {
      if (!r.success) {
        const code = r.error?.code;
        if (code && INVALID_TOKEN_CODES.has(code)) {
          const token = tokens[i];
          if (token) invalid.push(token);
        } else {
          logger.warn('FCM transient failure', { code: code ?? 'unknown' });
        }
      }
    });
    if (invalid.length > 0) {
      await Device.deleteMany({ token: { $in: invalid } });
    }
    logger.info('FCM wake-up sent', { date, success: response.successCount });
    return response.successCount;
  }
}

export const noopNotifier: BatchNotifier = {
  notifyBatchReady: async () => 0,
};

/** Convenience constructor for tests and server bootstrap. */
export function createNotifier(config: AppConfig): BatchNotifier {
  if (config.nodeEnv === 'test') return noopNotifier;
  return new FcmNotifier(config);
}

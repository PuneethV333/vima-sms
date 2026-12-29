import dotenv from 'dotenv';
import { z } from 'zod';

dotenv.config();

export const DEFAULT_SMS_TEMPLATE =
  'Dear parent, {name} was absent on {date}. Please contact the college. - NNPU';

/**
 * Hard ceiling from the spec. The daily cap can be configured lower, never
 * 96 or more (and the API refuses anything above 95).
 */
export const MAX_DAILY_SMS_PARTS = 95;

const rawEnvSchema = z.object({
  NODE_ENV: z.enum(['development', 'test', 'production']).default('development'),
  PORT: z.coerce.number().int().min(1).max(65535).default(3000),
  MONGODB_URI: z.string().min(1).default('mongodb://127.0.0.1:27017/vimasms'),
  NNPU_API_KEY: z.string().min(16),
  DEVICE_API_KEY: z.string().min(16),
  FIREBASE_PROJECT_ID: z.string().optional(),
  FIREBASE_CLIENT_EMAIL: z.string().optional(),
  FIREBASE_PRIVATE_KEY: z.string().optional(),
  FIREBASE_SERVICE_ACCOUNT_JSON: z.string().optional(),
  SMS_DAILY_LIMIT: z.coerce.number().int().min(1).max(MAX_DAILY_SMS_PARTS).default(MAX_DAILY_SMS_PARTS),
  SMS_GROUP_SIZE: z.coerce.number().int().min(1).max(20).default(20),
  SMS_GROUP_GAP_SECONDS: z.coerce.number().int().min(0).max(3600).default(90),
  SMS_MESSAGE_GAP_MS: z.coerce.number().int().min(0).max(60_000).default(3000),
  SMS_TEMPLATE: z.string().min(1).default(DEFAULT_SMS_TEMPLATE),
  STALE_SENDING_MINUTES: z.coerce.number().int().min(1).max(120).default(10),
  FORCE_HTTPS: z.enum(['true', 'false']).optional(),
  TRUST_PROXY: z.coerce.number().int().min(0).max(10).default(1),
});

export interface AppConfig {
  nodeEnv: 'development' | 'test' | 'production';
  port: number;
  mongodbUri: string;
  nnpuApiKey: string;
  deviceApiKey: string;
  firebase: {
    projectId?: string;
    clientEmail?: string;
    privateKey?: string;
    serviceAccountJson?: string;
  } | null;
  smsDailyLimit: number;
  smsGroupSize: number;
  smsGroupGapSeconds: number;
  smsMessageGapMs: number;
  smsTemplate: string;
  staleSendingMinutes: number;
  httpsOnly: boolean;
  trustProxy: number;
}

export function loadConfig(env: NodeJS.ProcessEnv = process.env): AppConfig {
  const parsed = rawEnvSchema.safeParse(env);
  if (!parsed.success) {
    const details = parsed.error.issues
      .map((issue) => `${issue.path.join('.')}: ${issue.message}`)
      .join('; ');
    throw new Error(`Invalid environment: ${details}`);
  }
  const e = parsed.data;
  if (e.SMS_DAILY_LIMIT >= 100) {
    throw new Error('SMS_DAILY_LIMIT must be below 100 (hard cap is 95 parts per IST day)');
  }

  const hasFirebase = Boolean(
    e.FIREBASE_SERVICE_ACCOUNT_JSON?.trim() ||
      (e.FIREBASE_PROJECT_ID?.trim() &&
        e.FIREBASE_CLIENT_EMAIL?.trim() &&
        e.FIREBASE_PRIVATE_KEY?.trim()),
  );

  return {
    nodeEnv: e.NODE_ENV,
    port: e.PORT,
    mongodbUri: e.MONGODB_URI,
    nnpuApiKey: e.NNPU_API_KEY,
    deviceApiKey: e.DEVICE_API_KEY,
    firebase: hasFirebase
      ? {
          projectId: e.FIREBASE_PROJECT_ID?.trim(),
          clientEmail: e.FIREBASE_CLIENT_EMAIL?.trim(),
          privateKey: e.FIREBASE_PRIVATE_KEY?.replace(/\\n/g, '\n'),
          serviceAccountJson: e.FIREBASE_SERVICE_ACCOUNT_JSON?.trim(),
        }
      : null,
    smsDailyLimit: e.SMS_DAILY_LIMIT,
    smsGroupSize: e.SMS_GROUP_SIZE,
    smsGroupGapSeconds: e.SMS_GROUP_GAP_SECONDS,
    smsMessageGapMs: e.SMS_MESSAGE_GAP_MS,
    smsTemplate: e.SMS_TEMPLATE,
    staleSendingMinutes: e.STALE_SENDING_MINUTES,
    httpsOnly: e.FORCE_HTTPS ? e.FORCE_HTTPS === 'true' : e.NODE_ENV === 'production',
    trustProxy: e.TRUST_PROXY,
  };
}

import mongoose from 'mongoose';
import { createApp } from './app';
import { loadConfig } from './config';
import { logger } from './logger';
import { ensureIndexes } from './models';
import { validateTemplate } from './sms';

async function main(): Promise<void> {
  const config = loadConfig();
  validateTemplate(config.smsTemplate);

  await mongoose.connect(config.mongodbUri);
  await ensureIndexes();

  const { app } = createApp(config);
  app.listen(config.port, '0.0.0.0', () => {
    logger.info('VimaSMS server listening', {
      port: config.port,
      env: config.nodeEnv,
      dailyLimit: config.smsDailyLimit,
      groupSize: config.smsGroupSize,
      groupGapSeconds: config.smsGroupGapSeconds,
      firebase: Boolean(config.firebase),
    });
  });
}

main().catch((err) => {
  logger.error('Server failed to start', {
    error: err instanceof Error ? err.message : String(err),
  });
  process.exit(1);
});

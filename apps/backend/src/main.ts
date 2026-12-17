import 'reflect-metadata';

import { NestFactory } from '@nestjs/core';
import type { NestExpressApplication } from '@nestjs/platform-express';

import { AppModule } from './app.module.js';
import { createLogger } from './common/logger.js';
import { type AppConfig, ConfigError, loadConfig } from './config/config.js';
import { configureApp } from './configure-app.js';

async function bootstrap(): Promise<void> {
  let config: AppConfig;
  try {
    config = loadConfig(process.env);
  } catch (error) {
    if (!(error instanceof ConfigError)) throw error;
    // Fail fast: name the variables, never their values (AC-BE4).
    console.error(error.message);
    process.exitCode = 1;
    return;
  }

  const logger = createLogger(config.logLevel);
  const app = await NestFactory.create<NestExpressApplication>(AppModule.register(config, logger), { bufferLogs: true });
  await configureApp(app);
  await app.listen(config.port, config.host);
  logger.info({ url: await app.getUrl() }, 'Backend listening');
}

await bootstrap();

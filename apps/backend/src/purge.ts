import 'reflect-metadata';

import { purgeDue } from './auth/purge.js';
import { Clock } from './common/clock.js';
import { loadConfig } from './config/config.js';
import { createPrismaClient } from './database/prisma.js';

async function run(): Promise<void> {
  const config = loadConfig(process.env);
  const prisma = createPrismaClient(config);
  try {
    const count = await purgeDue(prisma, new Clock(), config);
    console.log(JSON.stringify({ event: 'account_purge', count }));
  } finally {
    await prisma.$disconnect();
  }
}

try {
  await run();
} catch {
  console.error(JSON.stringify({ event: 'account_purge_failed' }));
  process.exitCode = 1;
}

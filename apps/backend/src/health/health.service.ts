import { Inject, Injectable } from '@nestjs/common';

import { PRISMA_CLIENT } from '../database/prisma.js';
import type { PrismaClient } from '../generated/prisma/client.js';

/** The longest a readiness probe waits for the database. */
export const READINESS_TIMEOUT_MS = 2000;

@Injectable()
export class HealthService {
  constructor(@Inject(PRISMA_CLIENT) private readonly prisma: PrismaClient) {}

  /** Runs `SELECT 1`; false when it fails or takes longer than {@link READINESS_TIMEOUT_MS}. */
  async isDatabaseReachable(): Promise<boolean> {
    let timer: NodeJS.Timeout | undefined;
    const timeout = new Promise<false>((resolve) => {
      timer = setTimeout(() => resolve(false), READINESS_TIMEOUT_MS);
    });
    const query = this.prisma.$queryRaw`SELECT 1`.then(
      () => true,
      () => false,
    );
    try {
      return await Promise.race([query, timeout]);
    } finally {
      clearTimeout(timer);
    }
  }
}

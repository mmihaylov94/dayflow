// The real application with the test doubles of the integration scenarios (captured mail and a local Google
// key), and the actions behind the control server. The Prisma client is always one of a run schema.
import { randomBytes } from 'node:crypto';

import type { NestExpressApplication } from '@nestjs/platform-express';
import { Test } from '@nestjs/testing';
import { createLocalJWKSet, exportJWK, generateKeyPair, SignJWT } from 'jose';
import type { Logger } from 'pino';

import { AppModule } from '../../src/app.module.js';
import { GoogleService } from '../../src/auth/google.js';
import { purgeDue } from '../../src/auth/purge.js';
import { Sessions } from '../../src/auth/sessions.js';
import { keyedDigest, lockEmail, lockInstallation, type Tx } from '../../src/auth/storage.js';
import { Clock } from '../../src/common/clock.js';
import type { AppConfig } from '../../src/config/config.js';
import { configureApp } from '../../src/configure-app.js';
import {
  ACCOUNT_TRANSACTION, bumpDataGeneration, commitRevision, limitLockWait, lockAccount, readAccountSync,
} from '../../src/database/account-lock.js';
import { PRISMA_CLIENT } from '../../src/database/prisma.js';
import { Prisma, type PrismaClient } from '../../src/generated/prisma/client.js';
import { MailService } from '../../src/mail/mail.service.js';
import { RetentionService } from '../../src/sync/retention.service.js';
import { ENTITY_ORDER, WIRE_ENTITIES } from '../../src/sync/wire.js';
import { testConfig } from '../support/app.js';
import type { AccountCounts, LiveActions } from './control.js';
import { FaultGuard, LiveClock } from './faults.js';
import { type CodeFileMail, listenError } from './lifecycle.js';
import { GOOGLE_AUDIENCE, invitedEmails, LiveError, LOOPBACK, PERSONAS } from './settings.js';

const KEY_ID = 'live';

export interface LiveBackend {
  app: NestExpressApplication;
  actions: Omit<LiveActions, 'secondsLeft'>;
}

export interface LiveOptions {
  prisma: PrismaClient;
  mail: CodeFileMail;
  logger: Logger;
  port: number;
}

/** Starts the application on 127.0.0.1:`port`. */
export async function startBackend({ prisma, mail, logger, port }: LiveOptions): Promise<LiveBackend> {
  const config = testConfig({
    port,
    authSecret: randomBytes(32).toString('hex'),
    registrationEmails: invitedEmails(),
    googleWebClientId: GOOGLE_AUDIENCE,
  });
  const clock = new LiveClock();
  const faults = new FaultGuard(async (tokenHash) =>
    (await prisma.session.findUnique({ where: { tokenHash }, select: { device: { select: { accountId: true, installationId: true } } } }))?.device);
  const { publicKey, privateKey } = await generateKeyPair('RS256');
  const keys = createLocalJWKSet({ keys: [{ ...await exportJWK(publicKey), kid: KEY_ID }] });
  // As in google-scenarios.ts: every check of the real verifier, with a local key instead of Google's.
  class LocalGoogle extends GoogleService {
    override signingKeys() { return keys; }
  }
  const verifier = new LocalGoogle(prisma, config, clock);
  const module = await Test.createTestingModule({ imports: [AppModule.register(config, logger)] })
    .overrideProvider(PRISMA_CLIENT).useValue(prisma)
    .overrideProvider(Clock).useValue(clock)
    .overrideProvider(MailService).useValue(mail)
    .overrideProvider(GoogleService).useValue(verifier)
    .compile();
  const app = module.createNestApplication<NestExpressApplication>({ bufferLogs: true });
  // Before configureApp, because Nest reads the global guards when it creates the routes.
  app.useGlobalGuards(faults);
  try {
    await withoutSignalHandlers(() => configureApp(app));
    // Without these overrides the application would send mail, ask Google or leave the run schema.
    if (app.get(PRISMA_CLIENT) !== prisma || app.get(MailService) !== mail || app.get(GoogleService) !== verifier) {
      throw new LiveError('The live backend does not use its test doubles; it was not started.');
    }
    await app.listen(port, LOOPBACK);
  } catch (error) {
    await app.close().catch(() => undefined);
    throw listenError(error, port);
  }

  /** The account and, when asked for, one of its devices; undefined when either does not exist. */
  async function dropTarget(email: string, installationId: string | undefined) {
    const account = await prisma.account.findUnique({ where: { email }, include: { devices: true } });
    const device = account?.devices.find((row) => row.installationId === installationId?.toLowerCase());
    if (!account || (installationId !== undefined && !device)) return undefined;
    return { accountId: account.id, email, ...(device && { installationId: device.installationId }) };
  }
  async function closeIdleConnections(): Promise<void> {
    app.getHttpServer().closeIdleConnections();
    // Answer only when the clients have seen their idle connections close; a request sent on one
    // in that instant would fail before it reached the server.
    await new Promise((resolve) => setTimeout(resolve, 100));
  }

  return {
    app,
    actions: {
      latestCode: (email) => mail.latest(email),
      ...databaseActions(prisma, config, clock, app.get(Sessions)),
      clock: () => clock.report(),
      pending: () => faults.pending(),
      purge: () => purgeDue(prisma, clock, config),
      retention: () => app.get(RetentionService).run(),
      failSync: (count, failure) => faults.sync.fail(count, failure),
      failMigration: (count, failure) => faults.migration.fail(count, failure),
      async dropPushResponse(email, installationId) {
        const target = await dropTarget(email, installationId);
        if (!target) return false;
        faults.sync.dropNext(target, (drop) => drop.accountId === target.accountId && drop.installationId === target.installationId);
        await closeIdleConnections();
        return true;
      },
      async dropMigrationResponse(email, installationId, step) {
        const target = await dropTarget(email, installationId);
        if (!target) return false;
        faults.migration.dropNext({ ...target, ...(step && { step }) }, (drop) =>
          drop.accountId === target.accountId && drop.installationId === target.installationId && drop.step === step);
        await closeIdleConnections();
        return true;
      },
      googleToken(name, nonce) {
        const persona = PERSONAS.get(name);
        if (!persona) throw new LiveError('Unknown persona.');
        const { email, sub, hd, emailVerified } = persona;
        const seconds = Math.floor(clock.now().getTime() / 1000);
        return new SignJWT({ email, email_verified: emailVerified, ...(hd && { hd }), nonce })
          .setProtectedHeader({ alg: 'RS256', kid: KEY_ID })
          .setIssuer('https://accounts.google.com').setAudience(GOOGLE_AUDIENCE).setSubject(sub)
          .setIssuedAt(seconds).setExpirationTime(seconds + 3600).sign(privateKey);
      },
    },
  };
}

/**
 * Nest's shutdown hooks close the application on a signal and then end the process, which would skip the
 * schema drop. Only the live run's own handlers may see a signal, so this removes the ones `body` adds.
 */
async function withoutSignalHandlers(body: () => Promise<void>): Promise<void> {
  const signals = ['SIGINT', 'SIGTERM', 'SIGHUP', 'SIGBREAK', 'SIGQUIT', 'SIGILL', 'SIGTRAP', 'SIGABRT', 'SIGBUS', 'SIGFPE', 'SIGSEGV', 'SIGUSR2'] as const;
  const before = new Map(signals.map((signal) => [signal, new Set(process.listeners(signal))]));
  await body();
  for (const signal of signals) {
    for (const listener of process.listeners(signal)) {
      if (!before.get(signal)?.has(listener)) process.removeListener(signal, listener);
    }
  }
}

/** The state changes a check cannot wait for. They use the application's own services and lock order. */
function databaseActions(prisma: PrismaClient, config: AppConfig, clock: LiveClock, sessions: Sessions) {
  const emailKey = (email: string) => keyedDigest(config.authSecret, 'email', email);
  const past = () => new Date(clock.now().getTime() - 1000);
  const locked = <T>(email: string, body: (tx: Tx) => Promise<T>): Promise<T> =>
    prisma.$transaction(async (tx) => {
      await lockEmail(tx, email);
      return body(tx);
    }, ACCOUNT_TRANSACTION);
  const ofAccount = (email: string, installationId?: string) =>
    ({ device: { account: { email } }, ...(installationId && { installationId }) });

  return {
    expireSessions: (email: string, installationId?: string) => locked(email, async (tx) =>
      (await tx.session.updateMany({ where: ofAccount(email, installationId), data: { expiresAt: past() } })).count),
    revokeSessions: (email: string, installationId?: string) => locked(email, async (tx) =>
      (await tx.session.deleteMany({ where: ofAccount(email, installationId) })).count),
    scheduleDeletion: (email: string) => locked(email, async (tx) => {
      const account = await tx.account.findUnique({ where: { email }, include: { devices: true } });
      if (!account || account.purgeAt) return undefined;
      for (const id of account.devices.map((device) => device.installationId).sort()) await lockInstallation(tx, id);
      await sessions.beginDeletion(tx, account.id);
      return (await tx.account.findUniqueOrThrow({ where: { email } })).purgeAt?.toISOString();
    }),
    ageCode: (email: string, purpose?: string) => locked(email, async (tx) =>
      (await tx.emailChallenge.updateMany({
        where: { emailKey: emailKey(email), codeHash: { not: null }, ...(purpose && { purpose }) },
        data: { expiresAt: past() },
      })).count),
    /**
     * Unless `expire` is set, what is live now keeps its remaining lifetime: a 180-day step for retention
     * would otherwise sign every device out. The rows move first, so nothing is expired in between.
     */
    async advanceClock(seconds: number, expire: boolean) {
      const kept = expire ? { sessions: 0, codes: 0 } : await prisma.$transaction(async (tx) => {
        const now = clock.now();
        const step = Prisma.sql`make_interval(secs => ${seconds}::double precision)`;
        return {
          sessions: await tx.$executeRaw`UPDATE sessions SET created_at = created_at + ${step}, renewed_at = renewed_at + ${step},
            expires_at = expires_at + ${step}, absolute_expires_at = absolute_expires_at + ${step}
            WHERE expires_at > ${now} AND absolute_expires_at > ${now}`,
          codes: await tx.$executeRaw`UPDATE email_challenges SET expires_at = expires_at + ${step}
            WHERE code_hash IS NOT NULL AND expires_at > ${now}`,
        };
      });
      clock.advance(seconds);
      return { ...clock.report(), kept };
    },
    /**
     * What a committed replace of an account with its own content does (`commitReplace` in
     * src/migration/modes.ts): one revision without rows, the next generation, the older push records
     * removed and `pruned_through` raised over them.
     */
    raiseGeneration: (email: string) => locked(email, async (tx) => {
      const account = await tx.account.findUnique({ where: { email } });
      if (!account || account.purgeAt) return undefined;
      await limitLockWait(tx);
      const state = await lockAccount(tx, account.id);
      if (!state) return undefined;
      const now = clock.now();
      const revision = state.lastRevision + 1n;
      await commitRevision(tx, account.id, revision, now);
      const dataGeneration = await bumpDataGeneration(tx, account.id, now);
      await tx.$executeRaw`DELETE FROM sync_processed_ops WHERE account_id = ${account.id}::uuid AND data_generation < ${dataGeneration}`;
      await tx.$executeRaw`UPDATE account_sync SET pruned_through = GREATEST(pruned_through, last_revision)
        WHERE account_id = ${account.id}::uuid`;
      return { dataGeneration, lastRevision: Number(revision) };
    }),
    accountCounts: (email: string): Promise<AccountCounts | undefined> => prisma.$transaction(async (tx) => {
      const account = await tx.account.findUnique({ where: { email }, select: { id: true } });
      const state = account && await readAccountSync(tx, account.id);
      if (!state) return undefined;
      const { accountId } = state;
      const counts = await tx.$queryRaw<{ entity: string; rows: number; tombstones: number }[]>(Prisma.join(
        ENTITY_ORDER.map((wire) => Prisma.sql`SELECT ${wire}::text AS entity,
          (SELECT count(*)::int FROM ${Prisma.raw(`"${WIRE_ENTITIES[wire]}"`)} WHERE account_id = ${accountId}::uuid) AS rows,
          (SELECT count(*)::int FROM tombstones WHERE account_id = ${accountId}::uuid AND entity = ${WIRE_ENTITIES[wire]}) AS tombstones`),
        ' UNION ALL '));
      return {
        accountId, lastRevision: Number(state.lastRevision), dataGeneration: state.dataGeneration,
        entities: Object.fromEntries(counts.map(({ entity, rows, tombstones }) => [entity, { rows, tombstones }])),
      };
    }, { isolationLevel: 'RepeatableRead' }),
  };
}

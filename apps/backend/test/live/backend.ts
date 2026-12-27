// The real application with the test doubles of the integration scenarios (captured mail and a local Google
// key), and the actions behind the control server. The Prisma client is always one of a run schema.
import { randomBytes } from 'node:crypto';

import type { NestExpressApplication } from '@nestjs/platform-express';
import { Test } from '@nestjs/testing';
import { createLocalJWKSet, exportJWK, generateKeyPair, SignJWT } from 'jose';
import type { Logger } from 'pino';

import { AppModule } from '../../src/app.module.js';
import { GoogleService } from '../../src/auth/google.js';
import { Sessions } from '../../src/auth/sessions.js';
import { keyedDigest, lockEmail, lockInstallation, type Tx } from '../../src/auth/storage.js';
import { Clock } from '../../src/common/clock.js';
import type { AppConfig } from '../../src/config/config.js';
import { configureApp } from '../../src/configure-app.js';
import { ACCOUNT_TRANSACTION } from '../../src/database/account-lock.js';
import { PRISMA_CLIENT } from '../../src/database/prisma.js';
import type { PrismaClient } from '../../src/generated/prisma/client.js';
import { MailService } from '../../src/mail/mail.service.js';
import { testConfig } from '../support/app.js';
import type { LiveActions } from './control.js';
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
  const clock = new Clock();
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

  return {
    app,
    actions: {
      latestCode: (email) => mail.latest(email),
      ...databaseActions(prisma, config, clock, app.get(Sessions)),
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
function databaseActions(prisma: PrismaClient, config: AppConfig, clock: Clock, sessions: Sessions) {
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
  };
}

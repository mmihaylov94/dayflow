import { randomInt, timingSafeEqual } from 'node:crypto';

import { Inject, Injectable } from '@nestjs/common';

import { Clock } from '../common/clock.js';
import { APP_CONFIG, type AppConfig } from '../config/config.js';
import type { Purpose } from '../mail/mail.service.js';
import { DAY, HOUR, keyedDigest, MINUTE, type Tx } from './storage.js';

export type Proof = 'verified' | 'invalid' | 'locked';

interface GoogleAttempt {
  attemptHash: string;
  installationId: string;
  sub: string;
  /** The display name of the verified token, kept until the mailbox is proven. */
  name: string | null;
}

const noGoogle = { googleAttemptHash: null, googleEmail: null, googleSub: null, googleInstallationId: null, googleName: null };

/** Every operation runs under the normalized email's transaction lock. */
@Injectable()
export class Challenges {
  constructor(@Inject(APP_CONFIG) private readonly config: AppConfig, private readonly clock: Clock) {}

  private key(email: string, purpose: Purpose) {
    return { emailKey: keyedDigest(this.config.authSecret, 'email', email), purpose };
  }

  private digest(email: string, purpose: Purpose, code: string): string {
    return keyedDigest(this.config.authSecret, 'code', email, purpose, code);
  }

  async issue(tx: Tx, email: string, purpose: Purpose, eligible: boolean, google?: GoogleAttempt): Promise<string | null> {
    const key = this.key(email, purpose);
    const where = { emailKey_purpose: key };
    const prior = await tx.emailChallenge.findUnique({ where });
    const now = this.clock.now();
    const sentAt = (prior?.sentAt ?? []).filter((t) => t.getTime() > now.getTime() - DAY);
    const suppressed = (prior?.lockedUntil && prior.lockedUntil > now) || sentAt.length >= 10 ||
      sentAt.filter((t) => t.getTime() > now.getTime() - HOUR).length >= 5;
    const issue = eligible && !suppressed;

    // Avoid reissuing a recently replaced or consumed code, even on a random collision.
    const history = prior?.codeHistory ?? [];
    let code: string;
    let codeHash: string;
    do {
      code = randomInt(1_000_000).toString().padStart(6, '0');
      codeHash = this.digest(email, purpose, code);
    } while (history.includes(codeHash));

    // Do identical database work for unknown, locked and capped addresses. Rewrite
    // suppressed rows unchanged, including any still-usable code and its expiry.
    const data = prior && !issue ? {
      codeHash: prior.codeHash,
      expiresAt: prior.expiresAt,
      attempts: prior.attempts,
      lockedUntil: prior.lockedUntil,
      codeHistory: prior.codeHistory,
      sentAt: prior.sentAt,
    } : {
      // Only a successful issue may replace a registration from either method.
      ...(issue && google ? {
        googleAttemptHash: google.attemptHash,
        googleEmail: email,
        googleSub: google.sub,
        googleInstallationId: google.installationId,
        googleName: google.name,
      } : noGoogle),
      codeHash: issue ? codeHash : null,
      expiresAt: new Date(now.getTime() + 10 * MINUTE),
      attempts: 0,
      lockedUntil: null,
      codeHistory: issue ? [...history.slice(-9), codeHash] : [],
      sentAt: issue ? [...sentAt, now] : [],
    };
    await tx.emailChallenge.upsert({ where, create: { ...key, ...data, failedAt: [] }, update: data });
    // Erase expired mailbox bindings on subsequent issuance without losing
    // rolling limits. Skip rows currently being updated by other transactions.
    if (purpose === 'verification') {
      await tx.$executeRaw`UPDATE email_challenges SET code_hash = NULL,
        google_attempt_hash = NULL, google_email = NULL, google_sub = NULL, google_installation_id = NULL, google_name = NULL
        WHERE (email_key, purpose) IN
          (SELECT email_key, purpose FROM email_challenges WHERE google_attempt_hash IS NOT NULL
           AND expires_at <= ${now} ORDER BY expires_at LIMIT 32 FOR UPDATE SKIP LOCKED)`;
    }
    // By a day past expiry even a lock started on the last valid attempt is over.
    await tx.$executeRaw`DELETE FROM email_challenges WHERE (email_key, purpose) IN
      (SELECT email_key, purpose FROM email_challenges WHERE expires_at <= ${new Date(now.getTime() - DAY)}
       LIMIT 32 FOR UPDATE SKIP LOCKED)`;
    return issue ? code : null;
  }

  async consume(tx: Tx, email: string, purpose: Purpose, code: string, proofValid: boolean, google?: Omit<GoogleAttempt, 'name'>): Promise<Proof> {
    const where = { emailKey_purpose: this.key(email, purpose) };
    const row = await tx.emailChallenge.findUnique({ where });
    const now = this.clock.now();
    // The pre-lock token lookup is only a hint. Check every binding again under
    // the email lock. Password submissions cannot spend a Google attempt.
    if (!row?.codeHash || row.googleAttemptHash !== (google?.attemptHash ?? null)) return 'invalid';
    if (google && (row.googleEmail !== email || row.googleSub !== google.sub ||
        row.googleInstallationId !== google.installationId.toLowerCase())) return 'invalid';
    if (row.expiresAt <= now || row.attempts >= 5 || (row.lockedUntil && row.lockedUntil > now)) {
      // Concurrent opportunistic cleanup may already have retired the row.
      if (google) await tx.emailChallenge.updateMany({
        where: { googleAttemptHash: google.attemptHash }, data: { codeHash: null, ...noGoogle },
      });
      return 'invalid';
    }
    const match = timingSafeEqual(Buffer.from(this.digest(email, purpose, code)), Buffer.from(row.codeHash));
    if (match && proofValid) {
      await tx.emailChallenge.update({ where, data: { codeHash: null, ...noGoogle } });
      return 'verified';
    }
    const failedAt = row.failedAt.filter((t) => t.getTime() > now.getTime() - DAY);
    failedAt.push(now);
    const lockedUntil = failedAt.length >= 15 ? new Date(now.getTime() + DAY) : null;
    const attempts = row.attempts + 1;
    await tx.emailChallenge.update({
      where, data: { attempts, failedAt, lockedUntil, ...(lockedUntil || attempts >= 5 ? { codeHash: null, ...noGoogle } : {}) },
    });
    return lockedUntil ? 'locked' : 'invalid';
  }

  async invalidateRecoveryCodes(tx: Tx, email: string): Promise<void> {
    await tx.emailChallenge.updateMany({ where: { emailKey: this.key(email, 'reset').emailKey, purpose: { in: ['reset', 'deletion'] } }, data: { codeHash: null } });
  }
}

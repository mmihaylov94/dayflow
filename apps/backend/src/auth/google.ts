import { randomBytes } from 'node:crypto';

import { Inject, Injectable } from '@nestjs/common';
import { createRemoteJWKSet, errors, jwtVerify, type JWTVerifyGetKey } from 'jose';
import { z } from 'zod';

import { Clock } from '../common/clock.js';
import { ProblemException } from '../common/problem.js';
import { APP_CONFIG, type AppConfig } from '../config/config.js';
import { PRISMA_CLIENT } from '../database/prisma.js';
import type { PrismaClient } from '../generated/prisma/client.js';
import type { GoogleNonce, GoogleSignIn, NonceRequest } from './contract.js';
import { googleDisplayName } from './display-name.js';
import { keyedDigest, MINUTE } from './storage.js';

type Purpose = NonceRequest['purpose'];
type Proof = Pick<GoogleSignIn, 'idToken' | 'nonce'>;

// The issuer's fixed JWKS endpoint is the only key source. jose shares in-flight
// requests, caches keys, and rate-limits refreshes on an unknown signing key.
const googleKeys = createRemoteJWKSet(new URL('https://www.googleapis.com/oauth2/v3/certs'));

const claims = z.object({
  sub: z.string().regex(/^[!-~]{1,255}$/),
  email: z.string().trim().toLowerCase().pipe(z.email().max(254)),
  email_verified: z.literal(true),
  hd: z.hostname().optional(),
  // Shown only, so an unusable value is ignored and never fails the proof.
  name: z.unknown().optional(),
  iat: z.int().nonnegative(),
  exp: z.int().positive(),
});

@Injectable()
export class GoogleService {
  constructor(
    @Inject(PRISMA_CLIENT) private readonly prisma: PrismaClient,
    @Inject(APP_CONFIG) private readonly config: AppConfig,
    private readonly clock: Clock,
  ) {}

  signingKeys(): JWTVerifyGetKey {
    return googleKeys;
  }

  private audience(): string {
    if (!this.config.googleWebClientId) throw new ProblemException('google_unavailable');
    return this.config.googleWebClientId;
  }

  // Protected challenges cannot cross operations or sessions. The account
  // transaction must still check that the bound session remains active.
  private binding(purpose: Purpose, authorization?: string): string | null {
    if (purpose === 'sign_in') return null;
    const token = /^Bearer +([A-Za-z0-9_-]{43})$/i.exec(authorization ?? '')?.[1];
    if (!token) throw new ProblemException('session_revoked');
    return keyedDigest(this.config.authSecret, 'google-session', token);
  }

  async issue(purpose: Purpose, authorization?: string): Promise<GoogleNonce> {
    this.audience();
    const sessionHash = this.binding(purpose, authorization);
    const nonce = randomBytes(32).toString('base64url');
    const tokenHash = keyedDigest(this.config.authSecret, 'google-nonce', nonce);
    const now = this.clock.now();
    const expiresAt = new Date(now.getTime() + 5 * MINUTE);
    await this.prisma.googleNonce.deleteMany({ where: { expiresAt: { lte: now } } });
    await this.prisma.googleNonce.create({ data: { tokenHash, purpose, sessionHash, expiresAt } });
    return { nonce, expiresAt: expiresAt.toISOString() };
  }

  private async verifiedPayload(idToken: string) {
    const audience = this.audience();
    const keys = this.signingKeys();
    try {
      const { payload } = await jwtVerify(idToken, async (header, token) => {
        if (typeof header.kid !== 'string' || !header.kid) throw new ProblemException('invalid_credentials');
        try {
          return await keys(header, token);
        } catch (error) {
          if (error instanceof errors.JWKSNoMatchingKey) throw new ProblemException('invalid_credentials');
          throw new ProblemException('google_unavailable');
        }
      }, {
        algorithms: ['RS256'],
        issuer: ['https://accounts.google.com', 'accounts.google.com'],
        audience,
        currentDate: this.clock.now(),
        requiredClaims: ['exp', 'iat', 'sub', 'nonce'],
      });
      // Google issues a single audience. Reject arrays even if one entry matches.
      if (payload.aud !== audience) throw new ProblemException('invalid_credentials');
      return payload;
    } catch (error) {
      // Library errors can carry the full claims. Never propagate or log them.
      if (error instanceof ProblemException) throw error;
      throw new ProblemException('invalid_credentials');
    }
  }

  async verify({ idToken, nonce }: Proof, purpose: Purpose, authorization?: string) {
    const sessionHash = this.binding(purpose, authorization);
    const payload = await this.verifiedPayload(idToken);
    if (payload.nonce !== nonce) throw new ProblemException('invalid_credentials');

    // One conditional DELETE determines the winner, committed independently
    // so even a failed link or password check cannot replay this proof.
    const tokenHash = keyedDigest(this.config.authSecret, 'google-nonce', nonce);
    const now = this.clock.now();
    const consumed = await this.prisma.googleNonce.deleteMany({
      where: { tokenHash, purpose, sessionHash, expiresAt: { gt: now } },
    });
    const parsed = claims.safeParse(payload);
    if (consumed.count !== 1 || !parsed.success) throw new ProblemException('invalid_credentials');
    const { sub, email, hd, name, exp, iat } = parsed.data;
    const seconds = Math.floor(this.clock.now().getTime() / 1000);
    if (iat > seconds || exp <= seconds) throw new ProblemException('invalid_credentials');
    return { sub, email, name: googleDisplayName(name), authoritative: email.endsWith('@gmail.com') || hd !== undefined };
  }
}

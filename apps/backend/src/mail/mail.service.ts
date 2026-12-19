import { Inject, Injectable, type OnModuleDestroy } from '@nestjs/common';
import { createTransport } from 'nodemailer';
import type { Logger } from 'pino';

import { LOGGER } from '../common/logger.js';
import { APP_CONFIG, type AppConfig } from '../config/config.js';

export type Purpose = 'verification' | 'reset' | 'deletion';

export abstract class MailService {
  /** A null code is a lock notice. Never put a code in the subject. */
  abstract send(email: string, purpose: Purpose, code: string | null): void;
}

@Injectable()
export class SmtpMailService extends MailService implements OnModuleDestroy {
  private readonly transport;
  private readonly pending = new Set<Promise<void>>();

  constructor(@Inject(APP_CONFIG) private readonly config: AppConfig, @Inject(LOGGER) private readonly logger: Logger) {
    super();
    const { host, port, security, auth } = config.smtp;
    this.transport = createTransport({
      host, port, auth,
      secure: security === 'tls',
      requireTLS: security === 'starttls',
      ignoreTLS: security === 'plain',
      connectionTimeout: 5000,
      greetingTimeout: 5000,
      socketTimeout: 10000,
      disableFileAccess: true,
      disableUrlAccess: true,
    });
  }

  send(email: string, purpose: Purpose, code: string | null): void {
    const action = { verification: 'email verification', reset: 'password reset', deletion: 'account deletion' }[purpose];
    const text = code === null
      ? `Dayflow paused ${action} for 24 hours after too many failed attempts.`
      : `Your Dayflow ${action} code is ${code}. It expires in 10 minutes. Never share this code.`;
    // Dispatch only after commit. A mail server's latency or refusal must not reveal membership.
    const delivery = this.transport.sendMail({
      from: this.config.smtp.from, to: email, subject: `Dayflow ${action}`, text,
    }).then(() => undefined, () => {
      this.logger.error('Authentication mail delivery failed');
    }).finally(() => this.pending.delete(delivery));
    this.pending.add(delivery);
  }

  async onModuleDestroy(): Promise<void> {
    await Promise.all(this.pending);
    this.transport.close();
  }
}

import { Inject, Injectable } from '@nestjs/common';

import { ProblemException } from '../common/problem.js';
import { APP_CONFIG, type AppConfig } from '../config/config.js';

/** Check account creation only. Existing credentials continue to work after removal. */
@Injectable()
export class RegistrationPolicy {
  constructor(@Inject(APP_CONFIG) private readonly config: AppConfig) {}

  allows(email: string): boolean {
    return this.config.registrationEmails.includes(email.trim().toLowerCase());
  }

  requireInvitation(email: string): void {
    if (!this.allows(email)) throw new ProblemException('registration_closed');
  }
}

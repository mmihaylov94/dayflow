import { Module } from '@nestjs/common';
import { APP_GUARD } from '@nestjs/core';

import { AccountController, AuthController } from './auth.controller.js';
import { AuthService } from './auth.service.js';
import { Challenges } from './challenges.js';
import { GoogleService } from './google.js';
import { AuthRateGuard } from './rate.guard.js';
import { RegistrationPolicy } from './registration-policy.js';
import { Sessions } from './sessions.js';

@Module({
  controllers: [AuthController, AccountController],
  providers: [AuthService, GoogleService, Challenges, Sessions, RegistrationPolicy, { provide: APP_GUARD, useClass: AuthRateGuard }],
  // Sessions: sync authenticates through authenticateForSync (V3-07).
  exports: [RegistrationPolicy, Sessions],
})
export class AuthModule {}

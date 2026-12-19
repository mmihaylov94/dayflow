import { Controller, Get, Header, Headers, HttpCode, Post } from '@nestjs/common';

import { AuthService } from './auth.service.js';
import { JsonBody, requestBody, responseBody, type ChangePassword, type ConfirmReset, type Email, type Register, type SignIn, type VerifyEmail } from './contract.js';

const verified = responseBody('verifyEmail');
const signedIn = responseBody('signIn');
const account = responseBody('account');
const devices = responseBody('devices');

@Controller('auth')
export class AuthController {
  constructor(private readonly auth: AuthService) {}

  @Post('register')
  @HttpCode(202)
  async register(@JsonBody(requestBody('register')) body: Register): Promise<void> {
    await this.auth.register(body);
  }

  @Post('verify-email')
  @HttpCode(200)
  @Header('Cache-Control', 'no-store')
  async verifyEmail(@JsonBody(requestBody('verifyEmail')) body: VerifyEmail) {
    return verified(await this.auth.verifyEmail(body));
  }

  @Post('codes/resend')
  @HttpCode(202)
  async resend(@JsonBody(requestBody('resend')) body: Email): Promise<void> {
    await this.auth.resend(body);
  }

  @Post('sign-in')
  @HttpCode(200)
  @Header('Cache-Control', 'no-store')
  async signIn(@JsonBody(requestBody('signIn')) body: SignIn) {
    return signedIn(await this.auth.signIn(body));
  }

  @Post('password-reset/request')
  @HttpCode(202)
  async requestReset(@JsonBody(requestBody('requestReset')) body: Email): Promise<void> {
    await this.auth.requestReset(body);
  }

  @Post('password-reset/confirm')
  @HttpCode(204)
  async confirmReset(@JsonBody(requestBody('confirmReset')) body: ConfirmReset): Promise<void> {
    await this.auth.confirmReset(body);
  }

  @Post('password/change')
  @HttpCode(204)
  async changePassword(@JsonBody(requestBody('changePassword')) body: ChangePassword, @Headers('authorization') authorization: string | undefined): Promise<void> {
    await this.auth.changePassword(body, authorization);
  }

  @Post('sign-out')
  @HttpCode(204)
  async signOut(@Headers('authorization') authorization: string | undefined): Promise<void> {
    await this.auth.signOut(authorization);
  }

  @Post('sign-out-others')
  @HttpCode(204)
  async signOutOthers(@Headers('authorization') authorization: string | undefined): Promise<void> {
    await this.auth.signOutOthers(authorization);
  }

  @Get('account')
  @Header('Cache-Control', 'no-store')
  async account(@Headers('authorization') authorization: string | undefined) {
    return account(await this.auth.account(authorization));
  }

  @Get('devices')
  @Header('Cache-Control', 'no-store')
  async devices(@Headers('authorization') authorization: string | undefined) {
    return devices(await this.auth.devices(authorization));
  }
}

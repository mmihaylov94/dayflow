import type { ServerResponse } from 'node:http';

import { Controller, Delete, Get, Header, Headers, HttpCode, Patch, Post, Res } from '@nestjs/common';

import { AuthService } from './auth.service.js';
import { JsonBody, recoveryBody, requestBody, responseBody, type ChangePassword, type ConfirmReset, type Email, type GoogleLink, type GoogleSignIn, type NonceRequest, type DeletionProof, type Register, type SignIn, type UpdateAccount, type VerifyGoogle, type VerifyEmail } from './contract.js';

const passwordRecovery = recoveryBody('signIn');
const googleAccepted = recoveryBody('googleSignIn');
const googleVerified = responseBody('verifyGoogle');
const googleNonce = responseBody('googleNonce');
const googleSignIn = responseBody('googleSignIn');
const verified = responseBody('verifyEmail');
const signedIn = responseBody('signIn');
const account = responseBody('account');
const updatedAccount = responseBody('updateAccount');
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
  async signIn(@JsonBody(requestBody('signIn')) body: SignIn, @Res({ passthrough: true }) res: ServerResponse) {
    const result = await this.auth.signIn(body);
    if ('cancellationToken' in result) {
      res.statusCode = 202;
      return passwordRecovery(result);
    }
    return signedIn(result);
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

  @Post('google/nonce')
  @HttpCode(200)
  @Header('Cache-Control', 'no-store')
  async googleNonce(@JsonBody(requestBody('googleNonce')) body: NonceRequest, @Headers('authorization') authorization?: string) {
    return googleNonce(await this.auth.googleNonce(body, authorization));
  }

  @Post('google')
  @HttpCode(200)
  @Header('Cache-Control', 'no-store')
  async googleSignIn(@JsonBody(requestBody('googleSignIn')) body: GoogleSignIn, @Res({ passthrough: true }) res: ServerResponse) {
    const result = await this.auth.googleSignIn(body);
    if ('token' in result) return googleSignIn(result);
    res.statusCode = 202;
    return googleAccepted(result);
  }

  @Post('google/verify')
  @HttpCode(200)
  @Header('Cache-Control', 'no-store')
  async verifyGoogle(@JsonBody(requestBody('verifyGoogle')) body: VerifyGoogle) {
    return googleVerified(await this.auth.verifyGoogle(body));
  }
}

@Controller('account')
export class AccountController {
  constructor(private readonly auth: AuthService) {}

  @Patch()
  @Header('Cache-Control', 'no-store')
  async updateAccount(@JsonBody(requestBody('updateAccount')) body: UpdateAccount, @Headers('authorization') authorization?: string) {
    return updatedAccount(await this.auth.updateAccount(body, authorization));
  }

  @Post('identities/google')
  @HttpCode(204)
  async linkGoogle(@JsonBody(requestBody('linkGoogle')) body: GoogleLink, @Headers('authorization') authorization?: string) {
    await this.auth.linkGoogle(body, authorization);
  }

  @Post('deletion/code')
  @HttpCode(202)
  async deletionCode(@Headers('authorization') authorization?: string) {
    await this.auth.deletionCode(authorization);
  }

  @Post('deletion')
  @HttpCode(202)
  async requestDeletion(@JsonBody(requestBody('requestDeletion')) body: DeletionProof, @Headers('authorization') authorization?: string) {
    await this.auth.requestDeletion(body, authorization);
  }

  @Delete('deletion')
  @HttpCode(204)
  async cancelDeletion(@Headers('authorization') authorization?: string) {
    await this.auth.cancelDeletion(authorization);
  }
}

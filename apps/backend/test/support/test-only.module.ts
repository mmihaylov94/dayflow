// Test-only routes, mounted beside the application in tests that need them. They are never part
// of AppModule, so the route-table and contract tests enumerate only production routes.
import { Body, Controller, Get, Header, Module, Param, Post } from '@nestjs/common';

import { ProblemException } from '../../src/common/problem.js';

@Controller('x')
export class TestOnlyController {
  @Get()
  ok(): { ok: true } {
    return { ok: true };
  }

  /** Answers a validation problem with field errors (AC-BE5 mechanism). */
  @Post('fields')
  fields(@Body() body: unknown): never {
    void body;
    throw new ProblemException('invalid', 'One or more fields are invalid.', [
      { field: 'title', code: 'too_long' },
      { field: 'changes[2].fields.notes.to', code: 'required' },
    ]);
  }

  /** An unexpected error whose message must never reach the client. */
  @Get('boom')
  boom(): never {
    throw new Error('internal detail: postgresql://dayflow:boom-secret@db.internal/dayflow');
  }

  /** Sets a cookie, whose value the access log must redact. */
  @Get('cookie')
  @Header('Set-Cookie', 'session=set-cookie-secret; HttpOnly')
  cookie(): { ok: true } {
    return { ok: true };
  }

  @Get('param/:id')
  param(@Param('id') id: string): { id: string } {
    return { id };
  }
}

@Module({ controllers: [TestOnlyController] })
export class TestOnlyModule {}

// Manual acceptance only. Never load .env or send to an address from configuration.
import console from 'node:console';
import process from 'node:process';
import 'reflect-metadata';
import { SmtpMailService } from '../dist/mail/mail.service.js';

const smtp = { host: '127.0.0.1', port: 1025, security: 'plain', from: 'dayflow@example.invalid' };
const mail = new SmtpMailService({ smtp }, {
  error() {
    console.error('Mailpit probe failed. Check the loopback tunnel and SMTP listener.');
    process.exitCode = 1;
  },
});
mail.send('probe@example.invalid', 'verification', null);
await mail.onModuleDestroy();
if (!process.exitCode) console.log('SMTP accepted the notice. Check the Mailpit inbox.');

// CI only. Exercise the real transport without printing a body, code or bearer credential.
import { randomBytes, randomUUID } from 'node:crypto';
import { setTimeout as delay } from 'node:timers/promises';

if (process.env.CI !== 'true') throw new Error('Requires the disposable CI stack');
const email = 'smoke@example.invalid';
const password = randomBytes(32).toString('hex');
const inbox = 'http://127.0.0.1:8025/api/v1';

async function post(route, body, expected) {
  const response = await fetch('http://127.0.0.1:3000/v1/auth/' + route, {
    method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body),
    signal: AbortSignal.timeout(15000),
  });
  if (response.status !== expected) throw new Error(route + ' returned ' + response.status);
}

await post('register', { email, password }, 202);
let message;
for (let retry = 0; retry < 30 && !message; retry++) {
  await delay(500);
  const list = await (await fetch(inbox + '/messages')).json();
  message = list.messages.find((item) => item.To.some((to) => to.Address === email));
}
if (!message) throw new Error('Mailpit did not capture registration mail');
const mail = await (await fetch(inbox + '/message/' + message.ID)).json();
const code = mail.Text.match(/\b\d{6}\b/)?.[0];
if (!code) throw new Error('No verification code in captured mail');
await post('verify-email', { email, password, code, installationId: randomUUID() }, 200);
console.log('Mailpit captured a working registration code');

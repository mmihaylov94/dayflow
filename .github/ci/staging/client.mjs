// CI only: the HTTP client of the staging rehearsal. It uses node:https directly, because a test
// needs a chosen source address, a test authority and a server address without DNS.
//
// Usage: node client.mjs <command> ... with
//   CLIENT_URL      origin, for example https://dayflow-api.mihaylov.io or http://127.0.0.1:3180
//   CLIENT_ADDRESS  the address to connect to instead of the name in CLIENT_URL
//   CLIENT_SOURCE   the local address to connect from (another client for the rate limits)
//   CLIENT_CA       file of the authority to trust
//   CLIENT_SECRETS  file that collects every secret, for the redaction check
//
//   expect <method> <path> <status> [<problem code>]     retries for 60 seconds
//   register <state> <email>                             202; the state file keeps the password
//   verify <state>                                       reads the code from Mailpit, signs in
//   sign-in <state> | signed-out <state>                 signed-out: the token is refused
//   mailbox <count> [<sender>]                           exactly so many messages, all from sender
//   forged                                               a forged address gets no new budget
//   bodies                                               body limits of proxy and backend
//   push <state> <title> | delete <state> <title>        stores the cursor
//   synced <state> <title,...>                           snapshot: exactly these tasks
//   reset <state> <old state>                            old cursor and generation are refused
// Output names requests and states only: no body, code, password or token.
import { randomBytes, randomUUID } from 'node:crypto';
import { appendFileSync, readFileSync, writeFileSync } from 'node:fs';
import http from 'node:http';
import https from 'node:https';
import { setTimeout as delay } from 'node:timers/promises';

const { CLIENT_URL, CLIENT_ADDRESS, CLIENT_SOURCE, CLIENT_CA, CLIENT_SECRETS } = process.env;
const INBOX = 'http://127.0.0.1:8025/api/v1';
const JSON_TYPE = 'application/json';
const PROBLEM = 'application/problem+json';

function check(condition, message) {
  if (!condition) throw new Error(message);
}

/** Keeps a value for the redaction check and masks it in the public log. */
function secret(value) {
  if (CLIENT_SECRETS) appendFileSync(CLIENT_SECRETS, `${value}\n`);
  if (process.env.GITHUB_ACTIONS === 'true') console.log(`::add-mask::${value}`);
  return value;
}

function request(method, path, { headers = {}, body } = {}) {
  const url = new URL(path, CLIENT_URL);
  const secure = url.protocol === 'https:';
  const payload = body === undefined || Buffer.isBuffer(body) ? body : Buffer.from(JSON.stringify(body));
  return new Promise((resolve, reject) => {
    const outgoing = (secure ? https : http).request({
      method,
      host: CLIENT_ADDRESS ?? url.hostname,
      port: url.port || (secure ? 443 : 80),
      path: url.pathname + url.search,
      servername: secure ? url.hostname : undefined,
      ca: CLIENT_CA ? readFileSync(CLIENT_CA) : undefined,
      localAddress: CLIENT_SOURCE,
      agent: false,
      timeout: 30_000,
      headers: {
        host: url.host,
        ...(payload === undefined ? {} : { 'content-type': JSON_TYPE, 'content-length': payload.length }),
        ...headers,
      },
    }, (response) => {
      const chunks = [];
      response.on('data', (chunk) => chunks.push(chunk));
      response.on('error', reject);
      response.on('end', () => {
        const text = Buffer.concat(chunks).toString('utf8');
        const type = String(response.headers['content-type'] ?? '').split(';', 1)[0];
        let json;
        if (type === JSON_TYPE || type === PROBLEM) json = JSON.parse(text);
        resolve({ status: response.statusCode, type, json });
      });
    });
    outgoing.on('timeout', () => outgoing.destroy(new Error(`${method} ${url.pathname}: no answer in 30 s`)));
    // A server may refuse a large body before it has read all of it.
    outgoing.on('error', reject);
    outgoing.end(payload);
  });
}

const load = (file) => JSON.parse(readFileSync(file, 'utf8'));
const save = (file, state) => writeFileSync(file, JSON.stringify(state), { mode: 0o600 });
const describe = ({ status, type, json }) => `${status} ${type}${json?.code ? ` ${json.code}` : ''}`;

async function post(path, body, expected) {
  const reply = await request('POST', path, { body });
  check(reply.status === expected, `POST ${path}: expected ${expected}, got ${describe(reply)}`);
  return reply.json;
}

async function messages() {
  const response = await fetch(`${INBOX}/messages`, { signal: AbortSignal.timeout(10_000) });
  check(response.ok, `Mailpit answered ${response.status}`);
  return (await response.json()).messages;
}

const syncHeaders = (state, generation = state.generation) => ({
  authorization: `Bearer ${state.token}`, 'dayflow-sync-protocol': '1', 'dayflow-data-generation': String(generation),
});

async function push(state, changes, cursor = state.cursor, generation = state.generation) {
  const batchId = `ci-${randomUUID()}`;
  return request('POST', '/v1/sync/push', {
    headers: { ...syncHeaders(state, generation), 'idempotency-key': batchId },
    body: { deviceId: state.installationId, batchId, cursor, changes },
  });
}

async function applied(file, state, changes, label) {
  const reply = await push(state, changes);
  check(reply.status === 200, `push ${label}: ${describe(reply)}`);
  const bad = reply.json.results.filter((result) => result.status !== 'applied');
  check(bad.length === 0, `push ${label}: an operation was ${bad[0]?.status} (${bad[0]?.code ?? 'no code'})`);
  state.cursor = reply.json.revision;
  save(file, state);
  console.log(`ok: push ${label}`);
}

const CREATED = '2027-01-05T08:00:00.000Z';
const CATEGORY = {
  opId: 'c1', entity: 'category', id: 'work_tasks', kind: 'create', origin: 'user',
  values: { name: 'Work', icon: 'work', color: 'blue', sort_key: 'a', created_at: CREATED },
};
const task = (id, title) => ({
  opId: 't1', entity: 'task', id, kind: 'create', origin: 'user',
  values: {
    title, category_id: 'work_tasks', priority: 'medium', reminder_at: null, goal_id: null, week_start: null, due_date: null, planned_time: null,
    series_id: null, occurrence_date: null, content_mode: 'notes', notes: null, completed_at: null, reopened_at: null, created_at: CREATED,
  },
});

const commands = {
  async expect(method, path, status, code) {
    let last = 'nothing';
    for (const deadline = Date.now() + 60_000; Date.now() < deadline; await delay(1000)) {
      try {
        const reply = await request(method, path);
        last = describe(reply);
        if (reply.status === Number(status) && (code === undefined || reply.json?.code === code)) {
          console.log(`ok: ${method} ${path} -> ${last}`);
          return;
        }
      } catch (error) {
        last = error.code ?? error.message;
      }
    }
    throw new Error(`${method} ${path}: expected ${status} ${code ?? ''}, last answer: ${last}`);
  },

  async register(file, email) {
    const state = { email, password: secret(randomBytes(24).toString('hex')), installationId: randomUUID(), generation: 1, cursor: 0, tasks: {} };
    save(file, state);
    await post('/v1/auth/register', { email, password: state.password }, 202);
    console.log('ok: registration accepted');
  },

  async verify(file) {
    const state = load(file);
    let message;
    for (let attempt = 0; attempt < 60 && message === undefined; attempt++) {
      message = (await messages()).find((item) => item.To.some((to) => to.Address === state.email));
      if (message === undefined) await delay(500);
    }
    check(message !== undefined, 'the registration mail did not arrive in 30 s');
    const mail = await (await fetch(`${INBOX}/message/${message.ID}`, { signal: AbortSignal.timeout(10_000) })).json();
    const code = /\b\d{6}\b/.exec(mail.Text)?.[0];
    check(code !== undefined, 'the registration mail holds no code');
    // Six digits also occur by chance in times and IDs, so the check looks for these two forms.
    secret(`"${code}"`);
    secret(`code is ${code}`);
    const { email, password, installationId } = state;
    const session = await post('/v1/auth/verify-email', { email, password, code, installationId }, 200);
    save(file, { ...state, token: secret(session.token), accountId: session.accountId });
    console.log('ok: the code from the mail verified the account');
  },

  async 'sign-in'(file) {
    const state = load(file);
    const { email, password, installationId } = state;
    const session = await post('/v1/auth/sign-in', { email, password, installationId }, 200);
    save(file, { ...state, token: secret(session.token) });
    console.log('ok: signed in');
  },

  async 'signed-out'(file) {
    const reply = await request('GET', '/v1/auth/account', { headers: { authorization: `Bearer ${load(file).token}` } });
    check(reply.status === 401, `a session from before still works: ${describe(reply)}`);
    console.log('ok: the session has ended');
  },

  async mailbox(count, sender) {
    const found = await messages();
    check(found.length === Number(count), `the mail server holds ${found.length} messages, expected ${count}`);
    if (sender !== undefined) check(found.every((item) => item.From.Address === sender), 'a message has another sender');
    console.log(`ok: the mail server holds ${count} message(s)`);
  },

  /** 120 requests a minute per operation and client. The answer to a permitted one is 401. */
  async forged() {
    let limited = false;
    for (let i = 0; i < 130 && !limited; i += 10) {
      const replies = await Promise.all(Array.from({ length: 10 }, (_, j) =>
        request('GET', '/v1/auth/account', { headers: { 'x-forwarded-for': `10.9.${i}.${j}`, 'x-real-ip': `10.8.${i}.${j}`, forwarded: `for=10.7.${i}.${j}` } })));
      check(replies.every(({ status }) => status === 401 || status === 429), `unexpected answer ${describe(replies[0])}`);
      check(i >= 110 || replies.every(({ status }) => status === 401), 'the budget of this client was already used');
      limited = replies.some(({ status }) => status === 429);
    }
    check(limited, '130 requests with a new forged address each were all accepted');
    console.log('ok: forged addresses share the budget of the real client');
  },

  async bodies() {
    // Inside every limit: the backend itself answers. It reads the body before it looks at the session.
    const headers = { 'dayflow-sync-protocol': '1', 'dayflow-data-generation': '1', 'idempotency-key': 'ci-large', authorization: `Bearer ${'x'.repeat(43)}` };
    const large = await request('POST', '/v1/sync/push', { headers, body: { padding: 'x'.repeat(15 * 1024 * 1024) } });
    check(large.type === PROBLEM && large.status !== 413, `a 15 MiB push did not reach the backend: ${describe(large)}`);
    const chunk = await request('PUT', `/v1/migration/uploads/${randomUUID()}/chunks/0`, {
      headers: { ...headers, 'content-type': 'application/octet-stream' }, body: Buffer.alloc(4 * 1024 * 1024),
    });
    check(chunk.type === PROBLEM && chunk.status !== 413, `a 4 MiB chunk did not reach the backend: ${describe(chunk)}`);
    // Every other route: the proxy refuses it, possibly before the whole body was sent.
    const other = await request('POST', '/v1/auth/register', { body: { padding: 'x'.repeat(2 * 1024 * 1024) } })
      .catch((error) => (['EPIPE', 'ECONNRESET'].includes(error.code) ? { status: 413, type: 'text/html' } : Promise.reject(error)));
    check(other.status === 413 && other.type === 'text/html', `a 2 MiB registration was not refused by the proxy: ${describe(other)}`);
    console.log('ok: large sync bodies pass the proxy, other large bodies do not');
  },

  async push(file, title) {
    const state = load(file);
    const id = randomUUID();
    const first = Object.keys(state.tasks).length === 0;
    state.tasks[title] = { id };
    await applied(file, state, [...(first ? [CATEGORY] : []), task(id, title)], `create "${title}"`);
    state.tasks[title].revision = state.cursor;
    save(file, state);
  },

  async delete(file, title) {
    const state = load(file);
    const { id, revision } = state.tasks[title];
    await applied(file, state, [{ opId: 'd1', entity: 'task', id, kind: 'delete', baseRevision: revision }], `delete "${title}"`);
  },

  async synced(file, expected) {
    const state = load(file);
    const titles = [];
    // Like a new device: the first page tells the generation.
    const headers = syncHeaders(state);
    delete headers['dayflow-data-generation'];
    let start;
    for (let after, page = 0; page < 20; page++) {
      const reply = await request('GET', `/v1/sync/snapshot${after ? `?after=${encodeURIComponent(after)}` : ''}`, { headers });
      check(reply.status === 200, `snapshot: ${describe(reply)}`);
      start ??= reply.json.startRevision;
      state.generation = reply.json.dataGeneration;
      headers['dayflow-data-generation'] = String(state.generation);
      titles.push(...reply.json.rows.filter((row) => row.entity === 'task').map((row) => row.values.title));
      after = reply.json.next;
      if (!reply.json.hasMore) break;
    }
    check(titles.sort().join() === expected.split(',').sort().join(), `the account holds the tasks ${titles.join()}, expected ${expected}`);
    save(file, { ...state, cursor: start });
    console.log(`ok: the account holds exactly ${expected}`);
  },

  /** After a reopening: the old generation, then the new one with a cursor from before. */
  async reset(file, oldFile) {
    const state = load(file);
    const old = load(oldFile);
    const change = [task(randomUUID(), 'must not be stored')];
    let generation = old.generation;
    for (const round of ['old generation', 'new generation']) {
      for (const reply of [
        await push(state, change, old.cursor, generation),
        await request('GET', `/v1/sync/changes?cursor=${old.cursor}`, { headers: syncHeaders(state, generation) }),
      ]) {
        check(reply.status === 409 && reply.json.code === 'resetRequired', `${round} with an old cursor: ${describe(reply)}`);
        generation = reply.json.dataGeneration;
      }
    }
    save(file, { ...state, generation });
    console.log('ok: an old cursor is refused with both generations');
  },
};

const [name, ...args] = process.argv.slice(2);
if (process.env.CI !== 'true') throw new Error('Requires the disposable CI stack');
if (!Object.hasOwn(commands, name)) throw new Error(`Unknown command ${name}`);
try {
  await commands[name](...args);
} catch (error) {
  console.error(`client ${name}: ${error.message}`);
  process.exitCode = 1;
}

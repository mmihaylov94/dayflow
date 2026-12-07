// F001: render the prototype's date and recurrence states in headless Edge for one locale and width.
// Usage: node cdp-f001.mjs <prototypeUrl> <outDir> <lang> [width]
// Dates: "Thursday shop" placed in the week of 28 Dec 2026 (ISO week 53) with deadline Thu 31 Dec 2026 and reminder
// Wed 30 Dec 2026 09:00. Recurrence: the prototype's Weekly repeat start state with Choose days Mon/Wed/Fri.
import { spawn } from 'node:child_process';
import { mkdirSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';
import { tmpdir } from 'node:os';

const [url, outDir, lang = 'en-US', widthArg = '412'] = process.argv.slice(2);
const width = Number(widthArg);
mkdirSync(outDir, { recursive: true });
const port = 9300 + Math.floor(Math.random() * 500);
const profile = join(tmpdir(), 'dayflow-f001-edge-' + lang + '-' + width);
const edge = spawn('C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe', [
  '--headless=new', '--disable-gpu', '--no-first-run', `--remote-debugging-port=${port}`,
  `--user-data-dir=${profile}`, `--lang=${lang}`, `--window-size=${width},915`, 'about:blank'], { stdio: 'ignore' });
const sleep = ms => new Promise(r => setTimeout(r, ms));
let targets;
for (let i = 0; i < 50; i++) {
  try { targets = await (await fetch(`http://127.0.0.1:${port}/json`)).json(); if (targets.some(t => t.type === 'page')) break; } catch {}
  await sleep(200);
}
const page = targets.find(t => t.type === 'page');
const ws = new WebSocket(page.webSocketDebuggerUrl);
await new Promise(r => ws.addEventListener('open', r));
let id = 0; const pending = new Map();
ws.addEventListener('message', e => { const m = JSON.parse(e.data); if (m.id && pending.has(m.id)) { pending.get(m.id)(m); pending.delete(m.id); } });
const send = (method, params = {}) => new Promise(r => { const n = ++id; pending.set(n, r); ws.send(JSON.stringify({ id: n, method, params })); });
await send('Emulation.setDeviceMetricsOverride', { width, height: 915, deviceScaleFactor: 2, mobile: true });
await send('Emulation.setLocaleOverride', { locale: lang });
await send('Page.enable');
await send('Page.navigate', { url });
await sleep(1500);
const js = async expr => { const r = await send('Runtime.evaluate', { expression: expr, awaitPromise: true, returnByValue: true }); return r.result?.result?.value ?? r.result?.exceptionDetails?.exception?.description ?? r.result?.exceptionDetails?.text; };
const shot = async name => { const r = await send('Page.captureScreenshot', { format: 'png' }); writeFileSync(join(outDir, name + '.png'), Buffer.from(r.result.data, 'base64')); };
const log = [];
const step = async (name, expr) => {
  log.push(name + ': ' + await js(expr)); await sleep(400); await shot(name);
  log.push(name + ': text=' + (await js(`document.getElementById('device').innerText.replace(/\\s+/g,' ').slice(0,900)`)));
};

await js(`localStorage.clear(); location.reload()`); await sleep(1500);
log.push('navigator.language=' + await js('navigator.language') + ' width=' + width);
const place = `(()=>{const t=db.tasks.find(t=>t.id==='shop');t.week='2026-12-28';t.due='2026-12-31';t.reminder='2026-12-30T09:00';persist();return 'placed'})()`;
await step('dates-1-weekly', `${place};week='2026-12-28';show('weekly');'ok'`);
await step('dates-2-detail', `openTask('shop');'ok'`);
await step('dates-3-editor', `begin(db.tasks.find(t=>t.id==='shop'),null,true);render();document.querySelector('.advanced')?.scrollIntoView({block:'start'});'ok'`);
await js(`localStorage.clear(); location.reload()`); await sleep(1500);
await step('repeat-1-weekly-mwf', `jump('repeat');draft.weekly='days';draft.days=[0,2,4];render();document.querySelector('.advanced')?.scrollIntoView({block:'start'});'ok'`);
await step('repeat-2-days-geometry', `JSON.stringify(Array.from(document.querySelectorAll('.days button')).map(b=>{const r=b.getBoundingClientRect();return [b.textContent,Math.round(r.x),Math.round(r.y),Math.round(r.width),Math.round(r.height),b.getAttribute('aria-pressed')]}))`);
writeFileSync(join(outDir, 'log.txt'), log.join('\n') + '\n');
ws.close(); edge.kill();
process.exit(0);

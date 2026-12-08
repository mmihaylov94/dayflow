// Walk the Dayflow prototype in headless Edge through the DevTools protocol and save screenshots.
// Usage: node cdp-walk.mjs <url> <outDir> <lang>
import { spawn } from 'node:child_process';
import { mkdirSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';

const [url, outDir, lang = 'en-US'] = process.argv.slice(2);
mkdirSync(outDir, { recursive: true });
const port = 9300 + Math.floor(Math.random() * 500);
const profile = join(outDir, '..', 'edge-profile-' + lang);
const edge = spawn('C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe', [
  '--headless=new', '--disable-gpu', '--no-first-run', `--remote-debugging-port=${port}`,
  `--user-data-dir=${profile}`, `--lang=${lang}`, '--window-size=412,915', 'about:blank'], { stdio: 'ignore' });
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
await send('Emulation.setDeviceMetricsOverride', { width: 412, height: 915, deviceScaleFactor: 2, mobile: true });
await send('Emulation.setLocaleOverride', { locale: lang });
await send('Page.enable');
await send('Page.navigate', { url });
await sleep(1500);
const js = async expr => { const r = await send('Runtime.evaluate', { expression: expr, awaitPromise: true, returnByValue: true }); return r.result?.result?.value ?? r.result?.exceptionDetails?.text; };
const shot = async name => { const r = await send('Page.captureScreenshot', { format: 'png' }); writeFileSync(join(outDir, name + '.png'), Buffer.from(r.result.data, 'base64')); };
const click = sel => js(`(()=>{const el=document.querySelector(${JSON.stringify(sel)}); if(!el) return 'missing ${sel.replace(/'/g, '')}'; el.click(); return 'ok'})()`);
const type = (sel, text) => js(`(()=>{const el=document.querySelector(${JSON.stringify(sel)}); if(!el) return 'missing'; el.focus(); el.value=${JSON.stringify(text)}; el.dispatchEvent(new Event('input',{bubbles:true})); return 'ok'})()`);

const log = [];
const step = async (name, actions) => { for (const a of actions) log.push(name + ': ' + await a()); await sleep(250); await shot(name); log.push(name + ': text=' + (await js(`document.getElementById('device').innerText.replace(/\\s+/g,' ').slice(0,700)`))); };

await js(`localStorage.clear(); location.reload()`); await sleep(1500);
await step('01-weekly', []);
await step('02-week-picker', [() => click('[data-act="browse-week"]')]);
await step('03-week-picker-next-month', [() => click('[data-act="month-next"]'), () => click('.week-option:last-of-type')]);
await step('04-weekly-after-cancel', [() => click('[data-act="dismiss"]')]);
await step('05-next-week', [() => click('[data-act="next"]')]);
await step('06-distant-week', [() => click('[data-act="next"]')]);
await step('07-profile', [() => click('[data-act="tab-profile"]')]);
await step('08-weekly-preserved', [() => click('[data-act="tab-weekly"]')]);
await step('09-inbox', [() => click('[data-act="tab-inbox"]')]);
await step('10-weekly-current', [() => click('[data-act="tab-weekly"]'), () => click('[data-act="browse-week"]'), () => click('[data-act="week-this"]'), () => click('[data-act="week-apply"]')]);
await step('11-category-picker', [() => click('[data-act="new"]')]);
await step('12-new-editor', [() => click('[data-act="choose-category"][data-i="5"]'), () => js(`document.activeElement?.id`)]);
await step('13-new-subtasks', [() => type('#title', 'Gym session'), () => click('[data-act="mode"][data-value="subtasks"]'), () => type('#rows input:last-child', 'Warm up'), () => js(`document.activeElement?.getAttribute('aria-label')`), () => js(`document.querySelectorAll('#rows input').length`)]);
await step('14-template-sheet', [() => click('[data-act="templates"]')]);
await step('15-template-applied', [() => click('[data-act="use-items"]')]);
await step('16-more-expanded', [() => click('[data-act="more"]')]);
await step('17-weekly-days', [() => click('[data-act="repeat"][data-value="Weekly"]'), () => click('[data-act="schedule"][data-value="days"]'), () => click('[data-act="day"][data-i="0"]'), () => click('[data-act="day"][data-i="2"]'), () => click('[data-act="day"][data-i="4"]'), () => js(`document.getElementById('body').scrollTop=9999`)]);
await step('18-saved', [() => click('[data-act="save"]')]);
await step('19-detail-shop', [() => js(`[...document.querySelectorAll('[data-act="open"]')].find(b=>b.textContent.includes('Thursday shop'))?.click()||'ok'`)]);
await step('20-detail-checked-all', [() => js(`[...document.querySelectorAll('[data-act="checkitem"][aria-pressed="false"]')].forEach(b=>document.querySelector('[data-act="checkitem"][data-id="'+b.dataset.id+'"]').click()); 'ok'`)]);
await step('21-edit-existing', [() => click('[data-act="edit"]'), () => js(`document.activeElement?.tagName`)]);
await step('22-editor-week-picker', [() => click('[data-act="more"]'), () => click('#week')]);
await step('23-week-conflict-validation', [() => click('[data-act="dismiss"]'), () => click('[data-act="more"]'), () => click('[data-act="save"]')]);
await step('24-inbox-new', [() => click('[data-act="cancel"]'), () => click('[data-act="confirm"]'), () => click('[data-act="tab-inbox"]'), () => click('[data-act="new"]'), () => click('[data-act="choose-category"][data-i="0"]'), () => click('[data-act="more"]')]);
writeFileSync(join(outDir, 'walk-log.txt'), log.join('\n'));
ws.close(); edge.kill();
process.exit(0);

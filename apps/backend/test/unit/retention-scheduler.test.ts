// V3-08 plan §4 "Schedule": the retention timer chain with injected timers and a fake job.
// No database, no real waiting.
import assert from 'node:assert/strict';
import { test } from 'node:test';

import { FIRST_RUN_DELAY_MS, RetentionScheduler, type RetentionTimers } from '../../src/sync/retention.scheduler.js';
import { memoryLogger } from '../support/app.js';

const MINUTE = 60_000;

function fakes(minutes: number, run: () => Promise<unknown> = () => Promise.resolve({})) {
  const pending: { id: number; callback: () => void; ms: number; cleared: boolean }[] = [];
  const timers: RetentionTimers = {
    setTimeout(callback, ms) {
      const entry = { id: pending.length, callback, ms, cleared: false };
      pending.push(entry);
      return entry;
    },
    clearTimeout(handle) {
      (handle as { cleared: boolean }).cleared = true;
    },
  };
  const state = { runs: 0, stops: 0 };
  const retention = {
    run: async () => {
      state.runs++;
      return await run() as never;
    },
    stop: () => void state.stops++,
  };
  const log = memoryLogger();
  const scheduler = new RetentionScheduler(retention, { syncRetentionIntervalMinutes: minutes }, log.logger, timers);
  const live = () => pending.filter((entry) => !entry.cleared);
  /** Fires the newest live timer and waits for the run it started. */
  const fire = async () => {
    const entry = live().at(-1);
    assert.ok(entry, 'no timer is scheduled');
    entry.cleared = true;
    entry.callback();
    await new Promise((resolve) => setImmediate(resolve));
  };
  return { scheduler, pending, live, fire, state, log };
}

test('an interval of 0 disables the scheduler: no timer is ever set', async () => {
  const f = fakes(0);
  f.scheduler.start();
  f.scheduler.onApplicationBootstrap();
  assert.equal(f.pending.length, 0);
  await f.scheduler.stop();
  assert.equal(f.state.runs, 0);
});

test('the first run is 15 minutes after start, then one interval after each run; start twice schedules once', async () => {
  const f = fakes(60);
  f.scheduler.start();
  f.scheduler.start();
  assert.equal(FIRST_RUN_DELAY_MS, 15 * MINUTE);
  assert.deepEqual(f.live().map((entry) => entry.ms), [15 * MINUTE]);
  assert.equal(f.state.runs, 0, 'nothing runs before the timer fires');
  await f.fire();
  assert.equal(f.state.runs, 1);
  assert.deepEqual(f.live().map((entry) => entry.ms), [60 * MINUTE]);
  await f.fire();
  assert.equal(f.state.runs, 2);
  assert.deepEqual(f.live().map((entry) => entry.ms), [60 * MINUTE]);
  await f.scheduler.stop();
});

test('a failed run is logged by class name only and the chain continues', async () => {
  const secret = 'account-123e4567 SELECT secret';
  const f = fakes(5, () => Promise.reject(new TypeError(secret)));
  f.scheduler.start();
  await f.fire();
  assert.equal(f.state.runs, 1);
  assert.deepEqual(f.live().map((entry) => entry.ms), [5 * MINUTE], 'the next run is still scheduled');
  const text = f.log.text();
  assert.ok(text.includes('TypeError'));
  assert.ok(!text.includes(secret), 'the error message was logged');
  await f.scheduler.stop();
});

test('stop cancels the pending timer and nothing runs afterwards; start after stop does nothing', async () => {
  const f = fakes(60);
  f.scheduler.start();
  const [entry] = f.live();
  await f.scheduler.stop();
  assert.equal(entry?.cleared, true);
  assert.equal(f.live().length, 0);
  f.scheduler.start();
  assert.equal(f.live().length, 0);
  assert.equal(f.state.stops, 0, 'no run was in progress, so none was asked to stop');
});

test('stop while a run is in progress asks it to stop, waits for it and schedules nothing more', async () => {
  let release: () => void = () => undefined;
  const gate = new Promise<void>((resolve) => { release = resolve; });
  const f = fakes(60, () => gate);
  f.scheduler.start();
  await f.fire();
  assert.equal(f.state.runs, 1);
  let stopped = false;
  const stopping = f.scheduler.stop().then(() => { stopped = true; });
  await new Promise((resolve) => setImmediate(resolve));
  assert.equal(f.state.stops, 1);
  assert.equal(stopped, false, 'stop returned before the run ended');
  release();
  await stopping;
  assert.equal(stopped, true);
  assert.equal(f.live().length, 0, 'a stopped scheduler must not schedule the next run');
});

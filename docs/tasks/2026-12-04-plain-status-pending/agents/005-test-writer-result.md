**Outcome:** D005 is done. The test file passes `node --check`. I ran no tests, as instructed.

**Changed lines** (all in `tools/workflow/collector.test.mjs`, in the plain-status pending test starting at line 2850):
1. **Port:** `w.port + 1` is now `let portA = await freePort(); while (portA === w.port) portA = await freePort();`. `freePort` already exists in the file (line 238). The loop covers the unlikely case that it returns the installed port.
2. **JSON precondition:** I added a `status --json` run in the same pending state, before the plain-status run. It asserts `JSON.parse(out).telemetry?.record_pending === true`. It also asserts the warning literal appears exactly once in the JSON stdout. That second check catches a fix that copies the warning into `report.notes`.
3. **Old check removed:** I deleted the earlier `includes(PENDING)` check on JSON output. The new assertions replace it.

**Kept unchanged:**
- The plain-status warning appears exactly once while pending.
- It appears 0 times after the setup rerun.
- The exit code matches the clean-state status.
- The warning is absent from stderr.
- `secret-marker` never appears in the output.
- The test uses its own warning literal, not an imported constant.

**Deviations:** none.

The expected RED failure point is unchanged. The new JSON assertions should pass on current production code. The test should still fail at the plain-output count (0, expected 1). I haven't confirmed that, because the implementer is changing production code.

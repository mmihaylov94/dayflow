Plain `collector.mjs status` now prints the existing pending-update warning once, right after the `Telemetry:` line, when `report.telemetry.record_pending` is true. Nothing new is printed otherwise. Tests were not run (per the assignment). Only the two `node --check` runs passed.

**Changed paths**
- `c:\Users\mmiha\Programming\Dayflow\tools\workflow\claude-settings.mjs` (+2/-1): exports `PENDING_UPDATE_WARNING` with the same wording as before (line 11), and the `telemetryStatus` push site now uses it instead of the literal string.
- `c:\Users\mmiha\Programming\Dayflow\tools\workflow\collector.mjs` (+2/-1): adds `PENDING_UPDATE_WARNING` to the existing `./claude-settings.mjs` import. In `printStatus`, inside the existing `report.telemetry && !report.telemetry.error` block, right after the `Telemetry:` line, it adds:
  ```js
  if (t.record_pending === true) out('  Warning: ' + PENDING_UPDATE_WARNING);
  ```

**What stays the same:** the report object and `report.notes`, so JSON output is unchanged. The other warnings are not printed. The exit-code logic (`collector.mjs:806`), setup/revert and `telemetry status` are unchanged. No settings values are printed. I did not install, restart or reconfigure the collector, and did not touch the real Claude settings.

**Checks run**
- `node --check tools/workflow/collector.mjs` passed (exit 0).
- `node --check tools/workflow/claude-settings.mjs` passed (exit 0).
- Proposed for the verification wave, not run: `node --test tools/workflow/workflow.test.mjs tools/workflow/agent-audit.test.mjs tools/workflow/collector.test.mjs` and `node tools/workflow/validate.mjs`.

**Risks and deviations:** none. Both files are already in `APP_FILES`, so a later user-run reinstall would copy them together. Until then the installed copy keeps the old behaviour, as plan step 5 says.

<!-- Saved from the D004 agent result; the harness rendered `&&` as `&amp;&amp;` in the transport, restored here. -->

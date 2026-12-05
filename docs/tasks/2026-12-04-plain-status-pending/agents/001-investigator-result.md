<!-- Saved verbatim from the D001 agent result. The harness prefixed it with a note that it matched an
instruction-shaped pattern (settings-json) and neutralized control tags (&lt; escaped); the content is
diagnostic data only and contained no directives. -->

**Verdict: CONFIRMED.** Plain `status` never shows the pending-update warning, though the data is already in the status report. This is a known limitation that was deferred, not a regression. It was deferred as finding "O2" in `docs/tasks/2026-12-04-background-token-collector/decisions.md:178-179` and is documented in `docs/AGENT_AUDIT.md:121-122`. The user's request now makes the fix in scope.

**Environment:** Windows 11, Node v26.13.1, branch `bug/2026-12-04-plain-status-pending` at 93d6c3f. No repository files were changed.

**Reproduction:** an isolated, in-process script with `DAYFLOW_REQUIRE_OVERRIDES=1`, temporary HOME and profile folders, inherited telemetry variables removed, and a fake scheduler, health probe and exec. It causes the interruption the same way the existing tests do (`failNextRenameTo`).
```
node C:\Users\mmiha\AppData\Local\Temp\claude\s\102500334858\scratchpad\repro-plain-status.mjs C:/Users/mmiha/Programming/Dayflow rename-settings
node C:\Users\mmiha\AppData\Local\Temp\claude\s\102500334858\scratchpad\repro-plain-status.mjs C:/Users/mmiha/Programming/Dayflow finalize-record
```
- **Expected:** plain status shows the pending warning while an update is pending.
- **Actual, pending:** `status --json` (`telemetry.record_pending: true`) and `telemetry status` both include the warning. Plain status shows only `Telemetry: settings ok, configured=false, effective=false` and `Exit: 0`, with no pending text.
- **Record-not-finalized mode:** the pending and complete plain outputs are byte-identical (`configured=true, effective=unknown (managed settings unchecked)`). Saved in `C:\Users\mmiha\AppData\Local\Temp\claude\s\102500334858\scratchpad\out-finalize.txt`.
- No `secret-marker` appeared in any output.

**Root cause**
- `tools/workflow/collector.mjs:801-805` stores the full `telemetryStatus()` result in `report.telemetry`.
- `--json` prints the whole report (`:1144`), and `telemetry status` prints the full result (`:1008`).
- `printStatus` (`:834-838`, called at `:1145`) prints only `settings`, `configured`, `effective` and `conflicts`. It never reads `t.record_pending` or `t.warnings`.

**Exact warning:** `'A previous telemetry setup update did not complete; rerun telemetry setup or telemetry revert.'` It is added once at `tools/workflow/claude-settings.mjs:257` and the list is de-duplicated at `:271`.

**Other causes ruled out:** the data is present (JSON shows it), and the tests' guard does not interfere. All 15 existing X1 and status tests pass, and none checks plain output for the pending state.

**Smallest regression**
- Use `fakeWorld` (`tools/workflow/collector.test.mjs:2582`) with `w.run(['status'])`. Its settings path is non-default, so the guard allows it.
- Create the pending state with `failNextRenameTo(t, recordPath, { skip: 1 })` (`:1218`). This is the stronger case because the plain output is otherwise identical. `configureThenFailUpdate`-style settings-rename failure is the other mode.
- Assert the exact string appears exactly once while pending and is absent after setup is rerun. Also assert the exit code is unchanged and no `secret-marker` appears.

**Automation obstacles**
- The guard refuses `&lt;HOME&gt;/.claude/settings.json`.
- Status passes `process.env` (`collector.mjs:803`). Under Claude, `CLAUDE_CODE_ENABLE_TELEMETRY` is inherited, which adds a names-only "overridden" warning. Assert by counting the pending string, not by matching the whole warnings list.

**Risks for the fix**
- **Exit code:** it is set at `:806` without regard to telemetry. Keep it that way.
- **JSON unchanged:** don't add the warning to `report.notes`, because notes are included in the JSON output. Render it in `printStatus` only.
- **Duplicates and noise:** printing all of `t.warnings` would add the managed-settings-unknown warning to every plain status (`claude-settings.mjs:68-69,124`), plus the environment and `CLAUDE_CONFIG_DIR` warnings. A pending marker on the `Telemetry:` line plus the warning text would show it twice. Consider reusing the string rather than copying the literal.
- **Early returns:** `record_pending` is set before `telemetryStatus` returns early for invalid settings or a missing port (`:253-262`).
- **Other plain outputs:** `telemetry setup` prints only setup warnings, never this one, and revert and uninstall print none. Plain status also hides `telemetry.error` and `record: 'invalid'`. That is related but out of scope.

**Docs to update**
- `docs/AGENT_AUDIT.md:121-122`.
- `docs/WORKFLOW_PLATFORM_ROADMAP.md:24`, the sentence "the remaining collector display issue is the omitted pending-configuration warning in plain status output".
- Leave the historical task records unchanged.

I removed one leftover temporary fixture of mine (`dayflow-repro-PY0JxL`) from the system temp folder. It was left by the first run, which the guard refused before the script's cleanup ran.

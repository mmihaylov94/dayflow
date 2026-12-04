# Review 006 — external review finding (settings update ordering)

Source: external review supplied by the user in prompts/002.md (not a workflow agent; no runtime ID).
Recorded 2026-12-04. Reviewed content: PR #7 head 6111ccd.

## Finding X1 (must-fix, reproducible)

Location: tools/workflow/claude-settings.mjs, `applySetup` (record written inside `replaceIfUnchanged`'s
`beforeRename` callback, before the settings rename).

The telemetry setup record is replaced before the Claude settings file. If the settings replacement fails,
the record describes values that were never applied. Subsequent setup reports a conflict, and revert cannot
fully remove the previous setup's values.

Reproduction requested (temporary files only):
1. Successfully configure telemetry on port 51234.
2. Attempt to change it to 51235.
3. Simulate EPERM when replacing the settings file, after the setup record has been written.
4. Retry setup and exercise revert.

Required: failing regression before production change; smallest underlying fix that preserves enough
previous state to recover from a failed or interrupted settings replacement; retry works; revert preserves
unrelated settings and removes setup-owned values; successful updates covered.

## Coordinator analysis (for routing only; not a verdict)

With the 51234 record, `planSetup` for 51235 records `OTEL_EXPORTER_OTLP_*` endpoint entries as
`{ before: 'absent', written: <51235 value> }`, dropping the 51234 value. After a failed rename the settings
still hold the 51234 value, which `previousWrite` no longer recognizes (conflict on retry), and `planRevert`
classifies it as drifted (kept). A crash between the record rename and the settings rename has the same
effect, so restoring the old record only in a `catch` would not cover interruption.

Disposition: accepted (2026-12-04, coordinator). Routed: regression → W-tests; fix → W-impl-A (owner of
claude-settings.mjs); independent check → W-reviewer.

# D023 result — dayflow-docs-updater W-docs (RESUME of D013; apply)

Runtime ID a052bf2cfc13c579d. Completed ~08:09Z (notification). Runtime-reported duration 249642 ms, 14 tool uses
(includes time blocked on a harness Edit permission prompt answered by the user); subagent_tokens 85839 is a
final-request figure. Saved verbatim.

---

The docs are updated. I ran no commands, so nothing was validated.

**Changed files**
- `docs/AGENT_AUDIT.md`:
  - New "Background collector (Windows)" section covering setup, the command table, locations, the data-directory rule, what is retained and discarded, the settings and opt-out rules, limits and open checks.
  - The old "Enable token capture" section is now "Manual receiver (alternative)", with a note not to combine it with `telemetry setup`.
  - The Maintenance section lists `collector.test.mjs` and the opt-in lifecycle tests.
  - The task-name row gives `Dayflow\TokenCollector` first, then root `DayflowTokenCollector`, per `candidateTaskNames`, and says `status` shows the actual name.
  - Folder names are limited to what `audit-store.mjs` confirms: `layout.json`, `sessions\`, `projects\`, and `collector\` (from `collector.mjs`).
- `docs/CI.md`: new "Workflow tooling CI" section with both check names, the Linux and Windows runner labels, the commands, the separate concurrency group, "not required by rules" and "Android checks unchanged".
- `docs/CLAUDE_WORKFLOW.md`: the test command now includes `collector.test.mjs`, with a pointer to the tooling CI and the opt-in tests. The token-capture sentence now names the collector.
- `.claude/skills/dayflow-test/SKILL.md`: the tooling test command now includes `collector.test.mjs`.
- `.claude/skills/dayflow-task/SKILL.md`: the receiver wording now names the installed collector or the manual receiver, and tells tasks not to install the collector or change global settings.
- `README.md`: the audit line now says "Windows background collector or manual receiver".

**Left unchanged**
- `AGENTS.md` and `CLAUDE.md`: they only link the audit guide, which now covers the collector.
- `.claude/skills/dayflow-bug/SKILL.md`: it has no receiver wording and its pointer to the audit guide is still correct.

**Placeholders, verbatim**
- `[COORDINATOR-EVIDENCE: tested-with]` is in `docs/AGENT_AUDIT.md`, in the "Existing historical runs cannot be reconstructed…" paragraph, just before "No measurements are invented".
- `[COORDINATOR-EVIDENCE: hosted-ci]` is in `docs/CI.md`, on the "Hosted result:" line of the new section.

**Covered from your delta:** the `DAYFLOW_AUDIT_HOME` refusal rule, in-memory counters and the sweep lag, the setup refusals, the `CLAUDE_CONFIG_DIR` warning, `bind` with an unreadable store, the deferred RR2/RR3 limits, the dedup across stores, and the four open checks.

**Statements I could not fully confirm in code**
- The "in-memory counters" and "sweep lag" wording follows your instructions. I checked `runWorker` in the earlier read, but not the post-repair worker code.
- The `bind` behavior with an unreadable store, the RR2/RR3 limits, and the dedup in `audit-report.mjs` come from your delta. I did not read those code paths.
- `install`'s refusal and the `status` mismatch note are confirmed (`hookMismatch`). I did not re-read the post-repair `telemetry setup` flow beyond the error codes and the `CLAUDE_CONFIG_DIR` warning text.
- "Windows-only `install`" and the `uninstall` flags match `collector.mjs`.
- The opt-out is documented as not verified.

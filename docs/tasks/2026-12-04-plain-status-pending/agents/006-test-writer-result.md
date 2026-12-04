All three checks passed on the frozen snapshot. The fingerprint was `5d2be7ce05831c137431f3e852887779235f0065087600b882e8680b559599d3` before and after each command, so nothing changed during the runs.

| # | Command | Exit | Pass | Fail | Skip | Duration |
|---|---|---|---|---|---|---|
| 1 | `node --test --test-name-pattern "plain status shows the pending-update warning" tools/workflow/collector.test.mjs` | 0 | 1 | 0 | 0 | about 0.35 s |
| 2 | `node --test tools/workflow/workflow.test.mjs tools/workflow/agent-audit.test.mjs tools/workflow/collector.test.mjs` | 0 | 227 of 229 | 0 | 2 | about 99 s |
| 3 | `node tools/workflow/validate.mjs` | 0 | n/a | n/a | n/a | n/a |

- **Command 1:** the regression that failed at RED now passes unchanged. It is the same test, and D005 only hardened its preconditions.
- **Command 2:** the two skips are both in workflow tests, and both are Windows limitations. One is executable-mode detection, because Windows executable bits don't model Unix modes. The other is symlink retention, because creating a file symlink is unavailable for this Windows account.
- **Command 3:** it printed "Workflow definitions and required files are valid."

**Environment:**
- OS and Node: Windows 11 (10.0.26300), Node v26.13.1.
- `DAYFLOW_*` variables: none were set, so no opt-in real-scheduler or real-Claude checks ran.
- `CLAUDE_CODE_*` variables: the session's own are inherited, including `CLAUDE_CODE_ENABLE_TELEMETRY`. The regression test strips telemetry-related variables for its own run.
- Fixtures were isolated and fake. I did not install, restart or stop the running collector, and I did not touch real Claude settings.

The full log of command 2 is at `C:\Users\mmiha\AppData\Local\Temp\claude\s\102500334858\scratchpad\suite.txt`.

I made no edits. Nothing failed unexpectedly. Gradle was not run, as instructed.

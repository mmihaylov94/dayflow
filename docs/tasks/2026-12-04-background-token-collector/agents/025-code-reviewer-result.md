# Code review gate close (D025, W-reviewer a7603ba44a020ef65)

Completed ~08:25Z; runtime-reported 106435 ms, 5 tool uses; subagent_tokens 23309 (final-request figure). Saved verbatim.
Verdict: APPROVED on snapshot 2, no remaining must-fix.

---

**D025 verdict on snapshot 2: approved, with no remaining must-fix items.**

Repair round 1 fixes every must-fix item from my first review, and the one test problem I raised last time is fixed. The D020 checks all pass, and nothing in them contradicts what I found in the source. I don't treat any of the deferrals as a blocker.

**What I checked against the D020 results**
- **Last round's test problem:** the agreeing-case `status` test now expects no `hook_data_dir` field and no `DAYFLOW_AUDIT_HOME` note, which matches what the product does. It is at `c:\Users\mmiha\Programming\Dayflow\tools\workflow\collector.test.mjs:2574-2577`.
- **D020's other test fixes:** these are the `/health` cached count, the POSIX-only path assertions, the real-default paths derived from the home directory, and the `WF` spacing typo. Each one fixes a test so it matches product behaviour I had already reviewed; none weakens a check of a real requirement.
- **Results:**
  - Simulated tests: 187 passed, 0 failed, and 2 skipped. The skips are the opt-in real tests, which were then run separately.
  - Validator: passed.
  - Real lifecycle checks: 14 passed, 0 failed (A2(a)–(e), A3, A5, A6, A17).
  - Real Claude check (A12): passed, with 2 `api_request` events stored, attributed to this checkout, nothing written to the legacy store and 4319 untouched.
  - Windows-only lock I/O test: ran and passed, not skipped.
  - Cleanup: confirmed.
- **Docs (optional):** I found no wrong statement about behaviour. `c:\Users\mmiha\Programming\Dayflow\docs\AGENT_AUDIT.md` lines 77-80 (data-dir rule), 125-127 (counts can lag) and 129-133 (5-minute loss window and known gaps) match the code.

**Moving snapshot (please record)**
The repo fingerprint changed during D020, from `92f29b45…3f3006` to `9dbd75b9…15fb12`. W-tests says this came from W-docs edits only, and that every `tools/workflow/*.mjs` file and `workflow-tools.yml` hashed the same at the start, after check 1 and at the end. I can't run commands, so I didn't compute those hashes myself. The record should name `9dbd75b9…15fb12` as the final snapshot, cite W-tests' hash comparison as the evidence that no code changed, and note that the docs edits were not covered by the check runs.

**Deferrals, none blocking.** Record each as a limitation:
1. **RR2:** a temporary file-system error while the supervisor publishes its lock at startup makes it exit with code 1. The next 5-minute trigger recovers it; stored data is not lost or misattributed.
2. **RR3:** the collector can briefly run with no owner, but only with three or more processes starting at once or a stall over 15 s. The next trigger restores a single owner.
3. **RR4:** `DAYFLOW_REQUIRE_OVERRIDES` is a development safety net, not a security boundary. After redirection it cannot detect a non-standard real `LOCALAPPDATA` or `XDG_DATA_HOME`.
4. **R4:** after a failed tombstone restore, a session can look unregistered for up to 60 s. Export may undercount or refuse a refresh during that time.
5. The data-dir mismatch check only sees the CLI's own environment. A non-default data dir needs a user-level `DAYFLOW_AUDIT_HOME`, as the docs say.
6. `/health` and `status` unknown-session counts can lag by up to 60 s. Counters are per worker and not persisted; `state.json` is not implemented.
7. The rollback path that restarts the previous task (R5) has only been exercised with the fake scheduler.
8. After a whole-process kill, up to about 5 minutes of telemetry can be lost.
9. Managed-settings status can show as unknown, and the effect of `CLAUDE_CONFIG_DIR` is unverified (warning only).
10. The real runs were non-elevated on an account in the Administrators group. Behaviour for a standard user is unverified, and the docs don't mention this.

**Still pending, not covered by this approval**
- Hosted CI on the PR head (A13): both jobs in "Workflow tooling CI", plus the existing Android checks.
- Checking the setup-node action SHA `8fccf151…` against v7.2.0.
- actionlint on `c:\Users\mmiha\Programming\Dayflow\.github\workflows\workflow-tools.yml` (not run).
- M1 manual acceptance by the user: a real-account install and `telemetry setup`, sign-in, reboot, sleep and battery changes, a normal VS Code conversation reaching the collector, and the `OTEL_LOGS_EXPORTER=none` opt-out.

This approval covers the source as I reviewed it plus the D020 results as reported. It does not cover any of the pending checks above.

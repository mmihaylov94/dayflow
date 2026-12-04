D038 — W-tests (RESUME). Product change landed (D035: claude-settings.mjs sha256 72e8f26b…2024; O1 drifted entries drop `previous`; O3 writeRecord unlinks its temp file on a failed rename). Docs landed (AGENT_AUDIT.md paragraph). All writes are now FROZEN. Be the single check runner on this content:
1. Record sha256 of claude-settings.mjs, collector.test.mjs and docs/AGENT_AUDIT.md before and after.
2. `node --test tools/workflow/workflow.test.mjs tools/workflow/agent-audit.test.mjs tools/workflow/collector.test.mjs` and `node tools/workflow/validate.mjs`.
3. If a NEW test (O1/O3/O4) fails because of a test bug, you may fix the test only, then rerun the full set once on the fixed content; report a product defect instead of fixing it.
Safety as before (no 4319/4320, no real settings/data dir, no scheduled tasks; opt-in real tests not run).
Return: counts per command, validator result, hashes before/after, any test fix made.

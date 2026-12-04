# Local acceptance evidence

Recorded after all readers/writers joined. Final source manifest: 002-content.json.
Fingerprint d959edb1bdd447acec431e9e6650a156b5799f65154d1f37d47a48bf0a2e057a.

- D012 scoped verification: 92 total / 90 passed / 0 failed / 2 expected Windows filesystem skips; validator and whitespace check passed.
- D007 full tooling run's 132 collector tests passed and are retained with the explicit delta/reviewer rationale. The three original failed wording assertions remain in that record; D012 verifies their corrected behavioral assertions.
- Independent D013 review closed without blockers. D009's exact doc clarification was applied once.
- Original coordinator snapshot: 200 requests / 21,493,163 tokens and all field totals/coverage unchanged; 4 unidentified lifecycle rows now separate from 6 normal workers.
- PR #8 merged as 8f77f7a32ed9dbc78954955a062333ab35f1750d after current-head CI passed.
- Follow-up changes are local and uncommitted on feat/2026-12-04-workflow-audit-efficiency. No new PR or remote CI, no installed-collector/settings/data change.
- Real Claude end-to-end overhead savings have not yet been measured. Codex worker model/effort and per-request token measurements were unavailable; no Claude session binding was invented.

Canonical results: ../agents/007-test-writer-result.md, ../agents/012-test-writer-result.md,
../agents/013-reviewer-result.md. Exact content delta: 002-delta.json.

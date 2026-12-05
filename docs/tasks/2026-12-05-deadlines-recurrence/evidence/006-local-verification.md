# Local verification (final content)

- Final content fingerprint: 70a3f7f002111aee0fd6a5bf13d37c2830cddcb4d00c7ceb8067925d47f40c2c (manifest evidence/005-content.json).
- Delta from the verified snapshot 004 (23c55047…c44f): evidence/005-prose-delta-from-004.json. Only documentation changed: AGENTS.md, CLAUDE.md, README.md and eight files under docs/ (D028 docs apply plus three coordinator prose fixes). No code, test, schema, build or workflow file changed, so the snapshot-004 checks remain valid for this content.
- Host and build checks (snapshot 004): agents/026-test-writer-result.md. `:composeApp:checkSharedSources build :composeApp:assembleAndroidDeviceTest` exit 0; 598 host tests across 39 suites, 0 failed, 0 skipped; lint 0 errors and the 2 known warnings (OldTargetApi, MissingApplicationIcon); 1.json equals HEAD; 2.json identity hash 00082b7445d88d81d02f0982c07b7168, byte-stable.
- Emulator acceptance: evidence/emulator-acceptance.md (passes 1–3 on the snapshot 002, 003 and 004 APKs; upgrade in place on the final schema; HeaderSemanticsAcceptanceTest 3/3). Screenshots: evidence/screenshots/.
- Code review: gate closed on snapshot 004 (reviews/005-code.md; agents/029-reviewer-result.md).
- Repair rounds: 2 per protocol plus 1 authorized by the owner (clarifications.md Q5).
- Not verified: CI for the PR head (pending publication); spoken TalkBack (deferred as instructed).
- Open for the owner: the seven UI defaults (DECISIONS P-21, decisions.md C-12); observations in evidence/emulator-acceptance.md; follow-ups Inbox, unfinished-task review, completion history, one reminder per task, and R-14.

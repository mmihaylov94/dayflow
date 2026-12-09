# Code reviewer brief (D007, W-review)

Task docs/tasks/2026-12-09-pilot-old-profile-version, repo root C:/Users/mmiha/Programming/dfp-old,
branch feat/2026-12-09-pilot-old-profile-version vs base origin/main (d6c3ae0). Content snapshot
fingerprint a0a9396e9d87b309804896d229cad42f888feefb021f30fcccb32f4d0cf0d1a4 (evidence/001-content.json). Review the complete working-tree diff (`git diff`
against HEAD; docs/tasks/ is audit and out of scope) against the request (prompts/001.md), the final
plan (plans/002-plan.md on top of agents/002-planner-result.md) and project rules (AGENTS.md
Architecture; docs/DESIGN.md Profile; docs/DECISIONS.md D-60/D-75).

Check especially: shared code free of Android APIs; the caption is a standalone plain Text (single
TalkBack node, no click/role, not merged with Log out); layout keeps Log out bottom-pinned and the caption
reachable at 200% text; the required versionName threading (App, PlannerRoot positional slot,
ProfileScreen, MainActivity, AcceptanceSupport); host test and device test correctness and whether
they would actually catch regressions (would the device tests compile against the code as written?);
buildConfig DSL; docs accuracy (claims of delivered vs pending, D-75 labeling of implementation defaults).

Checks are being run separately by the coordinator; their actual results will be sent to you before
your gate closes. Report findings by severity (blocker / major / minor / nit) with file:line evidence
and a concrete fix, plus what you verified. READ ONLY.

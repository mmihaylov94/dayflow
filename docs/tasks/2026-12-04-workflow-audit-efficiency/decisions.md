# Decisions

Recorded at 2026-12-04T15:24:42.1861811Z.

- PR #8 was explicitly authorized and merged as 8f77f7a32ed9dbc78954955a062333ab35f1750d after current-head CI passed.
- This follow-up is local implementation on a new feature branch. Its commit/push/PR is not authorized by the merge request. No publication is assumed.
- Retain diagnostic, regression, independent review and current-head CI gates; reduce bookkeeping and duplicate checks.
- Preserve raw capture and historical metrics. Correct historical prose with dated appendices, not rewritten measurements.

- Cross-platform audit evidence: normalize CRLF to LF for explicitly identified UTF-8 evidence hashing, reject invalid UTF-8 and unknown hash mode, retain original files. Git autocrlf must not corrupt replay; do not rewrite history or introduce repository-wide line-ending changes. This was found during implementation integration before final verification.

- D007: retain the 218 passing results and expected platform skip evidence; three failing assertions over-specified error/status wording. Root inspected the assertions and rejection behavior; correction must preserve rejection/no-state-mutation and local-unpublished guarantees. No failure is represented as pass.
- D008 P2 accepted: canonical filesystem identity protects generated outputs before an event is appended. Add Windows alias regression. Count wording changed from records to rows.
- D009: mechanically apply the independently reviewed exact prose clarification once; no extra docs-worker reasoning pass. Repair verification reruns workflow+report tests and validator; collector tests passed at unchanged relevant source and are not repeated.

- D013 accepted repair source and collector verification reuse. D008 P2 and count wording resolved; final gate still awaits actual D012 checks.
- The launcher's task.json contains its default delivery mode; it is not publication authorization. User authorized PR8 merge and new local changes, so local completion is the current delivery boundary.

- 2026-12-04T16:47:25.011Z: user explicitly authorized commit, push and PR to main, with all CI passing (prompts/002.md). This supersedes the earlier local-only delivery boundary. Do not merge this follow-up PR.

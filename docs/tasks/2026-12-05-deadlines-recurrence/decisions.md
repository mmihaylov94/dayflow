# Decisions

## User decisions

- U-1 (2026-12-05T18:28Z, user): Catch-up window for missed recurring occurrences is the last 7 days. See clarifications.md Q1.
- U-2 (2026-12-05T18:28Z, user): "This and following" replaces later unfinished occurrences, including individually changed ones; completed occurrences are kept. Q2.
- U-3 (2026-12-05T18:28Z, user): Editor order Title, Category, Notes, Week, Due date, Repeat, then delete at the end of the form. Q3.
- U-4 (2026-12-05T18:28Z, user): Roadmap milestone "v1.1: Trial readiness"; remove only the Today view from v2 (day assignment and backup/restore stay); recurrence and one reminder move out of v3. Q4.

## Coordinator choices

- C-1 (2026-12-05T18:29Z, coordinator): The draft plan already assumed every recommended answer and no facts changed, so [plans/001-draft.md](plans/001-draft.md) is recorded as the final plan by reference. No unchanged finalization pass was dispatched (WORKFLOW_EXECUTION.md, unchanged-plan shortcut). Independent critique still follows.
- C-2 (2026-12-05T18:29Z, coordinator): A new branch from origin/main is correct because the redesign (PR #17) is already merged at 776bda4.
- C-3 (2026-12-05T18:29Z, coordinator): Device acceptance uses emulator-5554 only. A physical device is also attached; it is not used without explicit authorization.

## Plan critique dispositions (reviews/001-plan.md), 2026-12-05T18:40Z, coordinator

- F-1 accept: real duplicate path on split; the current row moves to (newSeries, occurrence_date = new anchor) and new series start generated_through at the anchor.
- F-2 accept: the split must not drop stored missed history; the catch-up floor applies only to prepareOccurrences, and split regeneration covers anchor..old generated_through (U-1, U-2, prompt section 4).
- F-3 accept: keeps the repository free of time-zone reads; create/split write the first occurrence only and the ViewModel calls prepareOccurrences after a successful recurring save.
- F-4 accept: prepare failures caught separately; the week and due list still load.
- F-5 accept: a stopped series' last occurrence shows Repeat None and asks no scope question.
- F-6 accept: the midnight wait becomes testable (pure helper or viewModelScope timer; planner chooses).
- F-7 accept: add a week-placement repository test across the year boundary (and DST).
- F-8 accept: keep "differs from browsed week" and add "new task or week changed".
- F-9 accept: single transaction, touch only series that need generation; cheap and lowers re-query churn.
- F-10 accept as guidance: planner chooses between a minimal fake and one shared pure scope-decision helper, keeping ViewModel scope-prompt tests meaningful.
- F-11 accept: no click semantics on the current week's range (matches "no side effect").
- F-12 defer to implementer: use AutoMigration(1,2) only if supported by the configured Room KMP/KSP setup; otherwise a hand-written Migration. The Robolectric v1-fixture migration test is required either way.

## Contract clarifications from test preparation (agents/005-test-writer-result.md), 2026-12-05T19:05Z, coordinator

- C-4: A completed task with a past due date shows its plain due label ("Due Fri 4 Dec"), never "Overdue"; ordinary spaces around the U+00B7 separator.
- C-5: Completed tasks within a category keep creation order (createdAt, then id), regardless of due date (prompt: "then completed tasks ... preserve the existing creation order").
- C-6: saveScopeChoice: a repeat change wins (FOLLOWING_ONLY). Field comparison uses the normalized values that would be saved (trimmed title/notes as validation stores them), so whitespace-only edits do not prompt.
- C-7: Occurrence.repeatsAfter is true only when the series has a next grid date after this occurrence that is on or before seriesUntil (or seriesUntil is null). An earlier occurrence of a split old series therefore reports false and opens with Repeat None and no scope prompt (consistent with F-5).
- C-8: Repository preconditions (IllegalArgumentException) are checked before not-found/validation results and before any write.
- C-9: prepareOccurrences with through at or below generated_through writes nothing.

## Implementation decisions, 2026-12-05T20:30Z, coordinator

- C-10: Keep the approved `headerSecondary` palette token although the compact header no longer uses it; removing a palette token is a design-doc decision outside this task. Obsolete header symbols with no remaining test references are removed (D011).
- C-11: AutoMigration(1,2) accepted (implementer's F-12 choice). Room's generated SQL rebuilds `tasks` inside one transaction; TaskMigrationTest (v1 fixture) passed in the J2a integration check. Upgrade-in-place on the emulator remains required.
- C-12: The seven UI choices without a design target (agents/009-implementer-result.md "Unresolved UX decisions") are implementation defaults pending owner review; they are listed in the PR and are not recorded as approved design.

## Code review dispositions (reviews/002-code.md), 2026-12-05T20:05Z, coordinator — repair round 1

- R-1 accept (must-fix): a split ignored the old series' end and later pieces; fixed by C-13.
- R-2 accept (must-fix): split pieces must know each other so "This and following" (edit, stop, delete) and re-enabling a repeat never overlap later pieces. Chosen design C-13 (a chain identifier) instead of an owner-approved limitation, because the prompt requires that nothing creates duplicates and that stopping preserves history; this is an implementation route to confirmed behaviour, not a new product decision.
- R-3 accept (must-fix): split regeneration lower bound becomes exclusive max(new anchor, original occurrence date − 1 day); no generation before the original occurrence date.
- R-4 accept (must-fix): when the due date is unchanged by a "This and following" edit, the new series anchors at the occurrence date (the row keeps its individual due date); the editor's rule text uses the occurrence date unless the user changed the due date in this edit.
- R-5 accept (optional, cheap): correct the DayflowDatabase KDoc and docs wording: Room's generated AutoMigration rebuilds `tasks` in one transaction.
- R-6 accept as behaviour: a completed old occurrence on the date a row is moved to stays (history preserved; the user explicitly moved this occurrence). Recorded, no change.

### C-13 Series chains (repair design, 2026-12-05T20:05Z, coordinator)

- Schema (v2 is unreleased; regenerate 2.json, AutoMigration(1,2) stays): `task_series.chain_id TEXT NOT NULL`, indexed. A series created by create-with-repeat, or by converting a task that never belonged to a series, uses its own id as chain_id. Any series created from an occurrence that already has a series (split, or re-enabling repeat on an occurrence of an ended series) inherits that series' chain_id.
- Chain end E: the until_date of the chain's piece with the greatest anchor_date (null = open). Later pieces of occurrence X (series S, occurrence date D): pieces of the same chain with anchor_date > D, excluding S.
- "This and following" from X (split, stop, delete) applies to S from D onward and to every later piece: later pieces are ended (until_date = anchor_date − 1 day, so they generate nothing) and their unfinished rows deleted; their completed rows are kept (moved to the new series only when on its grid, within its bounds, and not colliding with an existing row in it).
- Split: new series N inherits chain_id and until_date = E (stop is never undone); generate N dates in (max(A, D − 1 day), min(max(A, G*), E)] where G* = max generated_through over S and the later pieces and A = the new anchor (R-3, R-4).
- Stop: S.until_date = D; later pieces ended as above.
- Delete "This and following": S.until_date = D − 1 day; this row and later unfinished rows in S and later pieces deleted.
- Occurrence gains `chainContinues: Boolean` (default false), read in the join: an active later piece exists (until_date null or ≥ anchor_date). `repeatsAfter` = own next grid date ≤ seriesUntil (or seriesUntil null) OR chainContinues. So an occurrence before a split boundary opens with its rule and "This and following" reaches the later pieces; re-enabling repeat (conversion) is reachable only when the chain has truly ended after this occurrence.
- Conversion (repeat set on a non-recurring task): if the task already has a series, the new series inherits its chain_id.

## Re-review and emulator dispositions (reviews/003-code.md), 2026-12-05T20:02Z, coordinator — repair round 2 (last)

- R-7 accept (must-fix, D018 N1): chain position is the series' own start, not its grid anchor. Add `task_series.start_date TEXT NOT NULL` (v2 unreleased; regenerate 2.json, AutoMigration(1,2) stays): the split date D for a split piece, the anchor for a created or converted series. An occurrence's chain position is max(occurrence_date, its series' start_date). Use start_date instead of anchor_date in the chainContinues subquery, findLaterPieces and findChainEnd.
- R-8 accept (must-fix, D018 N2): the chain end is read only from active pieces (until_date null or ≥ anchor_date).
- R-9 accept (must-fix, D018 N3; supersedes implementer choice 5): re-enabling a repeat on an occurrence of an ended chain moves that chain's completed rows that are after the new anchor and on the new grid into the new series, one per date (same rule as split step 5), so generation never adds a second row for such a date.
- R-10 accept (should-fix, emulator UI-1, .dayflow/deadlines-ui/06 and 07): when the list is at the top and the due overview appears or grows above the first category (e.g. after saving a task due today), the Lazy list keeps the previous first item as its anchor and the overview is scrolled out of view. Required behaviour: if the list was at the top before the change, it stays at the top so the overview is visible; a user who has scrolled down keeps their position. Cold start was observed correct.
- D019 open choices, 2026-12-05T20:16Z, coordinator: choice 1 accepted (a split piece starts at max(D, the old piece's start), which equals D in every ordinary case and keeps chain positions monotone); choice 2 accepted (completed rows from every piece of the chain after the new anchor).
- R-11 accept (must-fix, D019 choice 3, within repair round 2): re-enabling a repeat on occurrence X (original occurrence date D) of an ended chain with a due date moved earlier (anchor A < D) must not generate dates in (A, D) where the stopped piece still has rows. Apply the R-3 lower bound to conversion from an existing series: the new series' generation starts after max(A, D − 1 day) (e.g. generated_through = max(A, D − 1 day)). The moved row itself beside an old row on A stays as R-6 behaviour.

## Re-review dispositions (reviews/004-code.md), 2026-12-05T20:28Z — repair round 3, authorized by the owner (clarifications.md Q5)

- R-12 accept (must-fix, D023 N4; user-authorized round): use the occurrence's chain position P = max(D, its series' start) instead of D/the anchor in (a) the re-enable branch (new series start_date = P, generated_through = max(A, P − 1 day)) and (b) the split lower bound (max(A, P − 1 day)).
- R-13 accept (should-fix, D023 R-10 gap): KeepAtTopEffect must also keep the overview visible when the weekly screen re-enters composition with the overview already present while the list is at its top (compare with the last laid-out first key or keep the record beside listState).
- R-14 defer (optional, D023): limiting R-9 adoption on re-enable to rows at or after the chain position (history relink, no visible effect) is recorded as a follow-up; not changed in this round to keep the last round minimal.
- D024 note, 2026-12-05T20:36Z, coordinator: accepted that re-enabling with the due date moved later (A > D) stores start_date = P (the occurrence's chain position, < A), consistent with split pieces; generation still starts after max(A, P − 1 day) = A.

## Prompt 002: plan 003 critique dispositions (agents/032-critic-result.md), 2026-12-05T21:59Z, coordinator

Plan 003 (plans/003-revision.md) is final with these amendments; implementers apply them directly.

- Coordinator rejection of plan 003 "Existing emulator data … clear that data for the checks": the owner forbids clearing app data or uninstalling. Emulator checks use newly created tasks; the database may be backed up and restored with run-as if needed.
- K-1 accept (blocker), design (a) plus a test narrowing:
  - On re-enable, `clearChainFrom` keeps the row's own series (`keepSeriesId` = that series). On this path `repeatsAfter` is false, so that series has no grid date at or after the row's position within its end, and its high-water mark is at or past that end. It can never generate at or after P.
  - Restated invariant I-1: within a chain, no chain position after a piece's high-water mark lies in the ranges of two active pieces. Equivalently, generation can never produce two unfinished rows at one chain position.
  - Test: line 119 of RecurrenceReviewRegressionTest (`before.occurrence == after.occurrence`) was the test writer's strengthening, not the owner's assertion. `chainContinues` is derived and necessarily flips when a later piece is created. The test compares the rule-bearing fields instead: rule, series id, `seriesUntil`, `seriesAnchor` or equivalent, and occurrence date. The owner's assertion (`initialRepeat` equal before and after) and the id, `completedAt`, title, notes and due-date checks stay. Dec 8 must keep `seriesUntil` = Dec 10 under design (a).
- K-2 accept (major): when re-enable cuts or ends other pieces, the new series regenerates their deleted missed range with no catch-up floor. That is grid dates in (max(A, P − 1 day), max(A, G*)], where G* is the greatest high-water mark of the affected pieces. Its high-water mark is then set to that bound, using one helper shared with split step 6. Host test: today at least P + 14 days, and the missed occurrences are still present after re-enable.
- K-3 accept (minor): the test-support chain checker keys rows by chain position max(occurrence_date, series start_date) (R-7), consistent with I-1.
- K-4 accept (minor):
  - The re-enable confirmation (chainActiveAfter, FOLLOWING_ONLY) is recorded as an agent UX default pending owner review, in P-22 and the PR's unresolved decisions.
  - Simplifications accepted: drop the redundant `initial.repeat == null` term, and use a single P-bounded chain query for re-enable adoption candidates.
- K-5 accept (minor): after "Show fewer", if the toggle is not visible, scroll so that it is. Emulator check at 200% text or with 10 or more tasks due today.
- K-6 accept with limit:
  - Key the picker's `rememberSaveable` on the computed locale.
  - The owner's standing rule allows emulator-5554 (Android 16) only, so API 26–33 behaviour of `-u-fw-mon` is not device-verified. It is reported in the PR as a known limitation for the owner. No custom calendar.
- K-7 accept (optional): if `Locale.Builder().setLocale(base)` throws `IllformedLocaleException`, fall back to the base locale. Add a host test.

## Prompt 002: implementation deviations (agents/033-implementer-result.md, agents/034-implementer-result.md), 2026-12-05T22:15Z, coordinator

- D033 deviations 1–3 accepted, pending independent review:
  1. Split also takes its adoption candidates from the single P-bounded chain query.
  2. The split high-water mark uses max(lower, …).
  3. Split clears, and takes G* from, active pieces only.
  
  The reason is the same for all three: no completed row and generated unfinished row may share a position, and nothing may be generated before P. The test writer adds coverage for split adopting history from an ended piece.
- D033 deviation 4 accepted. A restarted row whose kept old series ends exactly at P reports `chainActiveAfter`. The extra confirmation can only appear if that row is stopped and a repeat is added again, and the cut back to P − 1 day deletes nothing. The test writer adds a `chainActiveAfter` test for a restarted row.
- D034 accepted:
  - The screen parameter keeps the name `onShowAllDue`, because App.kt is outside the slice.
  - The picker saver stores input mode as a boolean.
  - The headline uses the device locale (Material reads `LocalLocale`), which matches the prompt.

## Prompt 002: review 006 dispositions (agents/038-reviewer-result.md), 2026-12-05T22:35Z, coordinator. Repair round 1 of 2

- V-1 accept (should-fix, fixed now): adoption also relinks unfinished rows that sit after their own series' last date, the stray rows left by a reopen. They keep their id and edits, and are relinked only when on the new piece's grid, within its bounds, at or after P and not colliding. Off-grid stray rows stay where they are, and the new piece does not generate on their dates. Host tests cover the reviewer's scenario A (split after a reopened history row) and scenario B (restart after a reopened row past the stop), both with no duplicate after repeated prepares and a reopen. The I-1 wording then stays as stated.
- V-2 accept (nit): after "Show fewer", if the toggle is not fully visible, scroll to the "Due today" heading when the heading, the preview rows and the toggle fit in the viewport; otherwise scroll to the toggle as now.
- V-3 accept (nit): remove the debug `println` calls from RecurrenceReviewRegressionTest, folding values into assertion messages where useful.
- V-4 accept: plan 003's item-4 device-harness check is replaced by the emulator check, recorded explicitly in the evidence: no subtitle on overview rows, category rows keep "Due today", Overdue rows keep their dated labels.

## Prompt 002: emulator gate and documentation (agents/044-reviewer-result.md, agents/045-docs-result.md), 2026-12-05T23:19Z, coordinator

- **D044 gate closed** for snapshot `a5d6fb32…a2cd`, with V-2 and V-4 closed. The reviewer's evidence nit was fixed before commit: screenshot 23 was replaced with the en-US deadline picker capture, and the correction is noted in evidence/011.
- **Limitations reported in the PR rather than fixed:**
  - K-6: Monday-first on API 26–33 is not device-verified.
  - The two bug sequences and the re-enable prompt are host-verified only.
  - The second "Show fewer" scroll at 200% text was not run on the device.
  - Spoken TalkBack is deferred.
- **D045 deviations accepted:**
  - The R-14 follow-up sentences were dropped because R-14 is fixed.
  - The P-21 reason column also records the emulator results and limits.
  - AC-32 names the US and UK entry formats.
- **Coordinator prose fix:** README "last verified on 2026-12-05" now reads 2026-12-06, the date of the D042 run (00:43 EET).
- **Docs delta:** the change from snapshot 010 to 012 touches only the eight prose docs (evidence/012-prose-delta-from-010.json). The D042 checks and the D044 review are retained for the code, and no Gradle rerun is needed.
- **Not added to the docs:** the landscape picker scroll observation. It is stock Material behaviour and is recorded in evidence/011.

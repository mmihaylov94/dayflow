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

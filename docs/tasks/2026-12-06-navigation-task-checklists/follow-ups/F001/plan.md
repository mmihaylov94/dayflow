# F001 plan 001 (coordinator)

## Requested change

Fix the loss of a recurring task's notes on PR #22. A regression test that fails on the current code (RED) comes first and must pass after the fix (GREEN). Then an independent review, the audit, and delivery on the same branch and PR.

## F1-1: a title-only "This and following" edit mixes content sources

**Cause:** see `context.md`. On a split, mode and items come from the old series when `contentChanged` (draft vs. stored row) is false, but notes always come from the draft.

**Fix (scope decision S-F1-1, coordinator):** a split treats content as one unit: mode, notes and checklist template items.
- *Content changed in this save* means that, compared with the stored row, the draft has a different mode, different notes (notes mode only) or a different checklist structure. Structure is the ordered trimmed titles, as now.
- If content changed: the new piece takes the draft's mode, notes and items.
- If not: the new piece takes the old series' mode, notes and items together.
- Title, category, due date, reminder template and repeat keep their current rules.
- The edited occurrence always keeps the draft's own content, which is unchanged behaviour.
- Generated occurrences take the piece's unit, so their mode, notes and items always agree.
- Unchanged:
  - `createTask`, adding a repeat, and `restart` still use the draft.
  - Stopping the series and the "This occurrence" path are unchanged.
  - `changesSeries` already counts notes, so no new path is taken.

**Consequence (recorded as S-F1-2):** in a notes-only series where one occurrence's notes were edited with "This occurrence", a later title-only "This and following" edit used to copy that occurrence's notes to the following occurrences. Now they keep the series' notes. This follows the same rule as checklist items (finding 3 of critique 003). An intentional notes change made in the same save still propagates.

**Files:**
- `commonMain/.../data/TaskRepository.kt`: `split` and `newSeries` or their callers, plus the split KDoc steps 3 and the header.
- The fake (`FakeTaskOperations`) models no series pieces, so it needs no change.

## Regression tests

Repository tests in `androidHostTest/.../data/`. The test writer chooses the class: a new class, or additions to `TaskChecklistRecurrenceTest`.

- **R1 (must fail now):**
  - Setup: a weekly Notes task, "Bring receipts". Switch one occurrence to Checklist with "This occurrence" (a few items).
  - Action: reread that occurrence and save a draft that differs only in its title, with "This and following".
  - The edited occurrence keeps CHECKLIST mode, its items (ids and ticks) and null notes.
  - Every later unfinished occurrence, including generated ones, has the new title, NOTES mode, notes "Bring receipts" and no items.
  - The new piece's raw series row has mode `notes`, notes "Bring receipts" and no series items.
- **R2 (reverse; must fail now on the notes assertion):**
  - Setup: a weekly Checklist series with template items (for example bread, eggs). Switch one occurrence to Notes with "This occurrence".
  - Action: a title-only "This and following" edit.
  - The edited occurrence keeps NOTES and its notes.
  - Later occurrences have the new title, CHECKLIST mode, null notes and unchecked copies of the template items in order.
  - The new piece has mode `checklist`, null notes and the template items.
- **R3 (propagation; must pass before and after):**
  - (a) A Notes series: change the notes on an occurrence with "This and following". Later occurrences get the new notes.
  - (b) A Notes series: switch an occurrence to Checklist with "This and following". Later occurrences are CHECKLIST with those items and null notes.
  - (c) A Checklist series: change the items on an occurrence with "This and following". Later occurrences get the new structure.
  - (d) The reverse of R2 with a content change: the one-off Notes occurrence gets new notes as well as a new title with "This and following". Later occurrences become NOTES with those notes and no items.
  - Some of these may already exist in `TaskChecklistRecurrenceTest`. Reuse them, cite them, and add only what is missing.
- **R4 (S-F1-2; fails now):** a Notes series; one occurrence's notes changed with "This occurrence"; then a title-only "This and following" edit. Later occurrences keep the series' notes.
- **Invariant, asserted in R1–R4:** every occurrence row and series row with mode `checklist` has null notes, and every one with mode `notes` has no items.

## Ownership and sequence

1. **RED** (W-tests, resume): write R1–R4 and run them on the unfixed code (Gradle `--tests` filter). Record which fail and why. Owns test files only.
2. **Fix** (W-impl-A, resume): `TaskRepository.kt` only. Run the new tests and `TaskChecklistRecurrenceTest` and the recurrence tests in that package, focused.
3. **GREEN and host check** (W-tests, the sole Gradle runner, on frozen content): the regressions by name, then `./gradlew checkSharedSources build assembleAndroidDeviceTest --rerun-tasks` from `apps/mobile`, recording the content manifest.
4. **Independent review** (W-reviewer, resume, read-only) of the delta, R1–R4 and S-F1-1/S-F1-2, with the actual RED and GREEN evidence. **Docs** (W-docs, resume): `DATA_MODEL.md` "Series template" and the split row, plus any `DECISIONS`/`V1_SPEC` sentence that states the split content rule. These two run in parallel.
5. **Devices:** not run. This is a repository rule inside one transaction; the host tests use the real Room database through Robolectric. The UI and migration are unchanged.
6. **Delivery:** outcome report, commit, push to the same branch (the PR is already draft), the three required checks on the new head, then ready. No merge.

## Repair budget

At most two repair rounds for F1-1, none spent yet.

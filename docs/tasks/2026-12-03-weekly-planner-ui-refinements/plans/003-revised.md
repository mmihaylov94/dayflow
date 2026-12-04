<!-- Plan revision 003 (revised after critique). Author: coordinator. Reason: applies the accepted
plan-critique findings PC-1..PC-13 (reviews/001-plan-critique.md; dispositions in decisions.md).
Saved 2026-12-03T15:31Z. -->

# Plan revision 003

Revision 003 = plans/002-final.md with the amendments below. Where they conflict, this file wins.
Everything in 002 not amended here stays in force (acceptance criteria, file ownership, commands).

## Amended rules and acceptance criteria

1. **Expand on save or Show (PC-1, A-13; replaces 002 §2 "Expand on save or Show" and the
   "records expanded" wording in 3.8 and 3.9).** A successful save into the viewed week (create, edit or
   unchanged edit) and the "Saved to…" Show action *remove* the recorded choice for the destination
   week/category. The default rule then expands it because it contains the task. New host test: save into
   an untouched empty category, then move its only task to another week; the category collapses and has
   no recorded choice. Also: a manually collapsed populated category expands after a save into it.
2. **Pending reveal lifetime (clarifies 3.10).** A pending reveal is cleared by acknowledgement with its id,
   by selecting a different week, or by a newer reveal replacing it. It is not dropped merely because one
   emission does not yet contain the task (avoids the emission race).
3. **Collapsed spacing (PC-7; makes 3.11 concrete).** Category headers have no extra top padding; each
   header row is the 48dp minimum touch height; consecutive collapsed headers have nothing between them
   except an optional divider. No "No tasks" rows. The empty week keeps one "Nothing planned…" row (A-09,
   listed as an open review point in PR #3).
4. **Accessibility preserved (PC-10; adds to 3.7 and 5.1).** `heading()` stays on category headers and on
   the week range; the moved week range keeps `describeWeekRange` as its content description.
5. **Week header layout (PC-11).** The week range has its own full-width line, not shared with the arrows;
   the navigation row below holds previous arrow, "This week", next arrow. The editor's compact week row
   uses the same non-breaking display variant and lets "Change" wrap onto its own line. Letting the weekly
   header scroll with the list is a fallback only if the emulator shows too little list space in landscape
   at 200% text.
6. **Chooser sheet scrolls (PC-2; adds to 1.2).** The sheet's category list scrolls vertically so all six
   remain reachable in landscape at 200% text.
7. **CATEGORY focus (PC-5; replaces the (E) part of 4.2).** A CATEGORY focus target is verified by host
   test plus code review only; it cannot be produced on the device because the category is non-null and
   the real repository accepts catalog ids. Listed in "cannot prove" and in PR #3 limitations.

## Amended implementation detail

- **Icons (PC-12).** In `planner/PlannerIcons.kt`, build each `ImageVector` from the icon's SVG path string
  pasted verbatim via the common Compose `addPathNodes`/`PathParser` API (no hand-transcribed path
  commands), with a comment naming the source (Google Material icons/Symbols, Apache-2.0) and version.
- **Adapted general-Add test (PC-8).** The rewrite of `ptest/WeeklyPlannerEditorTest.kt:46-63` keeps its
  assertions on `initial == fields`, `showValidation`, `isSaving`, `failure`, `isConfirmingDiscard` and
  `rejectedErrors`, and adds: week controls closed, no focus request.

## Amended test-writer scope (PC-9)

In addition to 002's list, the test writer extends
`hosttest/WeeklyPlannerRepositoryIntegrationTest.kt`: after a real save, the pending reveal holds the stored
task's id and the row index becomes non-null once the content loads; after Show, the same plus expansion.

## Restored stage order and owners (PC-6, modified)

1. Implementer: 002 steps 1–6 (plus the amendments above); runs checkSharedSources and planner host tests.
2. Test writer: new and extended tests (002 list + PC-9).
3. Coordinator: dayflow-test (shared check, full host tests, build) and a first emulator walkthrough via
   dayflow-ui-review, so UI defects enter the same repair round as review findings.
4. Code reviewer: full diff, new-file list and verification. Brief includes the manual `java.*` /
   Android-only `androidx` import check and the coverage check of the adapted tests. Then implementer
   fixes (at most two repair rounds).
5. Coordinator: re-run affected checks and walkthrough steps on the final APK; record evidence tied to
   that content.
6. Docs updater (002 list, plus D-15's stale P-02 sentence).
7. Coordinator: dayflow-commit (commit, push to feat/weekly-planner-ui), dayflow-ci observation for the PR
   head, PR #3 description update. Keep draft; no ready transition; no merge.

## Amended walkthrough (PC-2, PC-3, PC-4, PC-13)

- Every adb command uses `-s emulator-5554`. Evidence goes under the ignored `.dayflow/` folder
  (`.dayflow/ui-review/`), with selected notes in verification.md. Never clear app data; the empty-week
  check uses an unused week.
- Step 3 adds: open the discard dialog and rotate; the dialog and fields survive.
- Steps 6 and 9: first add enough tasks to earlier categories that the target is below the fold, scroll to
  the top, then save into Fitness (last category). Capture before/after screenshots.
- Step 12 combinations (explicit):
  a. portrait, 200% text, cross-year week (28 Dec 2026 – 3 Jan 2027), light and dark: weekly header,
     chooser sheet, editor with keyboard;
  b. landscape, 200% text: weekly header and list space, chooser sheet (scroll to Fitness), editor with
     keyboard (Save/Cancel visible);
  c. landscape, 100% text, dark: weekly list and editor.
- Restore font scale, night mode, rotation and IME settings to their recorded original values afterwards.

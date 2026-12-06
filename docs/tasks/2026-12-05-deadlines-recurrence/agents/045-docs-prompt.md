Assignment: D045, dayflow-docs-updater, W-docs, resume, APPLY (prompt 002)
Goal and done condition: Apply your D037 draft (agents/037-docs-result.md) to the listed docs with the corrections below. No PENDING placeholder may remain except where noted for CI.
Ownership: docs/DECISIONS.md, docs/DATA_MODEL.md, docs/ARCHITECTURE.md, docs/DESIGN.md, docs/V1_SPEC.md, docs/IMPLEMENTATION_PLAN.md, docs/PRODUCT_SPEC.md, README.md. No code, task records or other files.

Corrections to the draft:
1. **V-1 (review 006, repair round 1).** Adoption is no longer limited to completed rows.
   - `findAdoptableInChainFrom` (TaskDao) and `adoptFromChain` (TaskRepository) take rows in the chain dated on or after P that are either completed, or unfinished and dated after their own series' last date. These are stray rows a reopen leaves behind.
   - A candidate moves only if it is after the new anchor, on the new grid and within the new piece's end. Only one row moves per date, and a completed row goes first. It moves with `updateSeriesLink` only, keeping its id, edits and completion state.
   - A stray row on a date already taken stays in its old series. This is accepted and in the same class as R-6.
   - Off-grid stray rows stay in their old series and nothing is generated on them.
   - Update the P-22 adoption sentence and the DATA_MODEL split and re-enable rows. The class names and I-1 wording are otherwise unchanged.
2. **V-2.** After "Show fewer", the list brings the "Due today" heading, the three preview rows and the toggle into view together. If they do not fit, it scrolls the toggle to the top. Nothing scrolls if the toggle is already fully visible. Use this in place of "the toggle is scrolled into view" in DESIGN and ARCHITECTURE.
3. **Counts.** On snapshot a5d6fb32…a2cd, `:composeApp:checkSharedSources build :composeApp:assembleAndroidDeviceTest` exited 0:
   - 635 host tests across 41 suites, 0 failures, 0 skipped (TaskSeriesChainTest 50, RecurrenceReviewRegressionTest 2);
   - lint 0 errors and 2 warnings (OldTargetApi, MissingApplicationIcon);
   - schemas unchanged (v2 identity hash 00082b74…7168).
   Use these in P-22, IMPLEMENTATION_PLAN and README. In README, say they were verified on the prompt 002 snapshot.
4. **Emulator evidence.** It now exists at `docs/tasks/2026-12-05-deadlines-recurrence/evidence/011-p002-emulator.md`; link it where the draft says PENDING. It ran on emulator-5554, API 36, with the snapshot 010 APK:
   - collapsed and expanded overview with 11 due today;
   - "Show fewer" restores the preview;
   - completing while expanded removes the toggle at three;
   - no subtitle on overview rows, while category rows keep "Due today" and Overdue keeps its dated label;
   - en-US and en-GB pickers in both flows start on Monday, with US entry MM/DD/YYYY and UK entry DD/MM/YYYY; select, save, reopen and force-stop keep the date.

   Not run on the device:
   - the "does not fit" second scroll at 200% text;
   - the two bug sequences (covered by host tests only, including a DB reopen);
   - API 26–33 (K-6).
5. **CI.** Do not claim a CI result in these docs. Follow the existing pattern: "CI for the pull request head" stays under **Not verified** in IMPLEMENTATION_PLAN, and the PR records the final-head CI. In ARCHITECTURE and V1_SPEC, say the emulator evidence is recorded and CI is recorded on the pull request. Do not leave "PENDING" for CI.
6. **K-1 check, as you flagged.** Read `restart` in `apps/mobile/composeApp/src/commonMain/kotlin/app/dayflow/data/TaskRepository.kt` and make the re-enable wording match it exactly. Keep the "agent default pending owner review" label for K-4.
7. Keep TalkBack deferred everywhere.

Return:
- the files changed;
- any deviation from the draft and why;
- anything you could not confirm.

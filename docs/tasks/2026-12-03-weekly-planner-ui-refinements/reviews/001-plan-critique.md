# Plan critique of plans/002-final.md — dayflow-plan-critic, returned 2026-12-03T15:28Z

Verbatim report (also saved as agents/003-plan-critic-result.md). Finding IDs PC-1..PC-13 used in
decisions.md correspond to the numbers below.

---

No blocking findings. I found six should-fix issues and six optional ones. Each is a small change to the plan.

## Should-fix

**1. Expand-on-save records a "manual" choice, which conflicts with U-06**
- **Where:** A-04, plan §2 "Expand on save or Show", criteria 3.8 and 3.9, step 1 (`planner/WeeklyPlannerViewModel.kt`).
- **Evidence:** In C4 the user chose the option where "untouched categories re-apply the rule: … becoming empty collapses". The draft's Q4 described the result as "no stale empty expanded sections". A-04 instead records "expanded" for the destination on every save or Show.
- **Consequence:** Say Shopping is empty and never toggled. You save "Buy milk" into it, then later move that task to another week. Shopping stays expanded but empty for the rest of the session, although you never touched it. No planned test covers this case.
- **Smallest fix:** On save or Show, remove the destination's recorded choice instead of writing "expanded". The category now holds the task, so the default rule expands it. This still overrides a manual collapse, as the prompt requires, and later refreshes cannot undo it while the task is there. The code size is the same (a map remove instead of a put). Update A-04, 3.8 and 3.9, and add one host test: save into an untouched category, move its only task away, and check it collapses with no recorded choice.

**2. The chooser sheet is never checked at 200% text or in landscape, and nothing requires it to scroll**
- **Where:** Criteria 1.2 and 5.3, walkthrough step 12, step 4 (sheet).
- **Evidence:** Step 12 repeats only steps 1, 3 and 6, so the sheet (step 2) is skipped. A landscape phone at 200% has about 360dp of height, and six icon-and-label rows of at least 56–64dp may not fit. The plan does not say the sheet content scrolls.
- **Consequence:** Some categories could be unreachable in landscape at large text, and the planned walkthrough would not notice.
- **Smallest fix:** In step 4, require the sheet content to scroll vertically. Add step 2 to the step 12 repeats.

**3. The walkthrough leaves out the hardest large-text cases**
- **Where:** Walkthrough steps 11 and 12, criteria 5.3 and 2.5 (E).
- **Evidence:**
  - Step 12 says "in dark mode, at 200% text and in landscape" without saying whether these are tested together or separately. Portrait at 200% (the narrowest layout) is not clearly covered.
  - Step 11 checks the longest range, "28 Dec 2026 – 3 Jan 2027", at 100% text only.
  - Criterion 2.5 (E) says the discard dialog survives rotation, but no step opens the dialog and rotates.
- **Consequence:** The prompt's "avoid awkward wrapping at large text sizes" and its portrait/landscape check could pass without the worst case ever being looked at.
- **Smallest fix:** List the combinations in step 12: weekly header at 200% in portrait on the cross-year week, plus landscape, in both light and dark. Add "rotate with the discard dialog open" to step 3.

**4. The reveal walkthrough does not force a scroll**
- **Where:** Walkthrough steps 6 and 9, criteria 3.8 and 3.9 (E).
- **Evidence:** No setup puts the target row offscreen. Step 5 does this for validation ("enough notes"), but steps 6 and 9 don't.
- **Consequence:** With a short week the row is already visible, so "fully visible above the floating button" proves nothing about scrolling. That is exactly the gap U-05 depends on the emulator to fill.
- **Smallest fix:** Before steps 6 and 9, add enough tasks to earlier categories that the target is below the fold, and save into Fitness (the last category) while scrolled to the top. Record the before and after screenshots.

**5. The CATEGORY focus check cannot be run on the emulator**
- **Where:** Criterion 4.2 "(E) A CATEGORY target focuses the dropdown without opening its menu", and §4 limits.
- **Evidence:** A CATEGORY error now only comes from a repository rejection (A-06). `EditorFields.category` becomes non-null, and the real `TaskRepository` always accepts enum IDs, so the emulator cannot trigger a `CategoryUnknown` rejection. The walkthrough rightly does not include it.
- **Consequence:** An E criterion that cannot be met. The prompt asks for unavailable checks to be stated explicitly.
- **Smallest fix:** Mark it as checked by host test plus code review only, and add it to the §4 "cannot prove" list and the PR #3 limitations.

**6. No owner or stage position for the emulator walkthrough and code review**
- **Where:** Plan §3. The draft's steps 8 (coordinator verification) and 9 (code review, then fixes) were dropped from the final plan.
- **Evidence:** The final plan's Coordinator line covers only the task record, the commit and push, and the PR text. §4 lists the walkthrough without owner or timing. "Docs updater (after review fixes)" is the only mention of review.
- **Consequence:**
  - The walkthrough could run before review fixes, leaving evidence that no longer matches the pushed content.
  - The review brief would not include the manual checks the plan itself relies on: AGENTS.md says to check `java.*` and Android-only `androidx` imports by hand, and §5 asks reviewers to confirm the narrowed CategoryMissing coverage.
- **Smallest fix:** Restore the explicit order:
  1. Implementer steps 1–6.
  2. Test writer.
  3. Code reviewer, whose brief includes the `java.*`/Android-only `androidx` check and the test-adaptation coverage check, then implementer fixes.
  4. Coordinator runs `dayflow-test` and the walkthrough via `dayflow-ui-review` on the final APK (re-running affected steps after any later fix).
  5. Docs.
  6. Commit, push, `dayflow-ci` check on the PR head, and the PR #3 text.

**7. "Excessive spacing in collapsed sections" has no concrete criterion or step**
- **Where:** Criterion 3.11 "(E spacing)", step 4.
- **Evidence:** `WeeklyPlannerScreen.kt` gives every header `padding(top = 16.dp)` plus a 48dp-minimum button, so six collapsed headers take roughly 64dp each. The plan removes the "No tasks" rows but never says what happens to this padding, and the E check has no target.
- **Consequence:** Half of the prompt item could be judged by eye only, or left as it is.
- **Smallest fix:** State the rule in 3.11 and step 4, for example: headers have no extra top padding, each header row is the 48dp touch height, and consecutive collapsed headers have nothing between them except an optional divider.

## Optional

**8. Keep the existing assertions when rewriting the old general-Add test.** The rewrite of `WeeklyPlannerEditorTest.kt:46-63` should keep the assertions on `initial == fields`, `showValidation`, `isSaving`, `failure`, `isConfirmingDiscard` and `rejectedErrors`. It should also check that the new week-controls flag starts false and there is no focus request. The plan's wording ("Rewrite … as …") could drop them. The other adaptations lose nothing meaningful: "all errors reported together" is still covered by `overLimitTitleAndNotesShowErrorsWithCounts`, and the CATEGORY display path moves to 4.2.

**9. Extend the Room integration test.** `WeeklyPlannerRepositoryIntegrationTest.kt` is described as checking that "the repository meets what the ViewModel expects from the fake". Room emits asynchronously, which is the real reveal race. Two assertions in the existing tests would cover it: after save, the pending reveal holds the stored task's ID, and the row index becomes non-null once content loads; after Show (lines 124–125), the same plus expansion.

**10. Avoid accessibility regressions when restructuring.** State explicitly that `heading()` stays on category headers and the week range, and that the moved range keeps `describeWeekRange` as its content description (currently `WeeklyPlannerScreen.kt:62-65` and `:195`). Criterion 3.7 doesn't mention either.

**11. Large-text layout needs fallbacks.**
- If the growing week header stays pinned, landscape at 200% may leave very little list space. §5 notes this risk but gives no fallback (for example, letting the header scroll with the list).
- A date joined with non-breaking spaces that is wider than its row gets broken mid-word, which is worse than a normal break. Give the range the full width, not a row shared with the arrows.
- The editor's compact week row (label, range, Change) should use the same display variant and let Change wrap onto its own line.

**12. Icons: reduce transcription risk.** A-07 is sound. Material3 1.13.0 brings no icons artifact, and the material-icons line is a separate, older dependency. To cut the "hand-copied paths" risk in §5, paste each icon's SVG `d` string verbatim into the common `addPathNodes`/`PathParser` API, and record the exact source and version in the comment.

**13. Emulator hygiene and docs nits.**
- Prefix every adb command with `-s emulator-5554`, not just the install. The settings commands are listed bare. With two devices attached a bare `adb shell` fails rather than reaching the phone, but the `dayflow-ui-review` skill requires an explicit serial.
- Save evidence under the ignored `.dayflow/` folder, as the workflow and skill require, not the session scratchpad, which is temporary.
- For the empty-week check, navigate to an unused week; never clear app data.
- Docs: D-15's text "Showing all six category headings (P-02) stays proposed" becomes stale once P-02 is confirmed. Consider listing A-09 (keeping the week-level "Nothing planned…" line) as an open review point in PR #3.

## What I checked and what I didn't
- **Read:** AGENTS.md, CLAUDE_WORKFLOW.md, the `dayflow-task` and `dayflow-ui-review` skills, the task record (`prompts/001.md`, `clarifications.md`, `decisions.md`, both plans, `status.md`, `verification.md`, `task.json`), every file under `planner/`, `App.kt`, `TaskResults.kt`, `TaskOperations.kt`, `TaskInputValidation.kt`, `WeekStart.kt`, the planner commonTest files (editor, week navigation, PlannerText), `FakeTaskOperations.kt`, the Room integration test, `composeApp/build.gradle.kts`, `libs.versions.toml`, `MainActivity.kt`/`AndroidManifest.xml`, and V1_SPEC.md/DECISIONS.md.
- **Confirmed as stated in the plan:** the test line numbers to adapt, the absence of an icons dependency in the build files, no schema changes, no new dependencies, and no Android-only APIs required by the design.
- **Not opened:** `WeeklyPlannerCompletionTest.kt` and `TaskGroupingTest.kt` beyond a grep showing neither uses the changed APIs.
- **Not verified:** that the `ModalBottomSheet`/`ExposedDropdownMenuBox` APIs in Compose Multiplatform 1.13 match the plan's assumptions, and the emulator's API level or TalkBack availability. Nothing was compiled or run.

Files most relevant to the findings:
- `c:\Users\mmiha\Programming\Dayflow\docs\tasks\2026-12-03-weekly-planner-ui-refinements\plans\002-final.md`
- `c:\Users\mmiha\Programming\Dayflow\docs\tasks\2026-12-03-weekly-planner-ui-refinements\decisions.md`
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\WeeklyPlannerScreen.kt`
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\WeeklyPlannerViewModel.kt`
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonTest\kotlin\app\dayflow\planner\WeeklyPlannerEditorTest.kt`
- `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\androidHostTest\kotlin\app\dayflow\planner\WeeklyPlannerRepositoryIntegrationTest.kt`

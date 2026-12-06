**Outcome: one blocker and one major finding.** With the plan as written, the owner's committed R-14 test will still fail, so step 6 ("D031's committed red tests turning green") can't be met. Separately, re-enabling a repeat can now permanently delete stored missed occurrences. The rest is minor or optional. Items 3 and 4 match prompt 002.

## Findings

**1. Blocker: the owner's R-14 test still fails after the fix (item 2, step 6)**
- **Evidence:**
  - `RecurrenceReviewRegressionTest.kt:103` captures `before` after the Dec 10 stop. Line 119 then checks `assertEquals(before.occurrence, after.occurrence, "$stage: 8 Dec occurrence (rule, end date)")`.
  - `Occurrence` is a data class, and its constructor includes `seriesUntil` and `chainContinues` (`Task.kt:51-56`).
  - **Mismatch 1, end date:** the plan cuts S1's end from Dec 10 back to Dec 9 ("That end is cut back to Dec 9 by `clearChainFrom`"), so `seriesUntil` changes.
  - **Mismatch 2, unavoidable:** the restart inserts S3 starting Dec 10. Dec 10 is after Dec 8, so `chainContinues` (`TaskDao.kt:17-22`) changes from false to true under any restart design.
  - Today the test fails earlier, at line 117 (Weekly instead of Daily). The plan's trace stopped there.
- **Consequence:** the implementer would have to edit the owner's test on their own, or change equality in a way that breaks `distinctUntilChanged` refreshes.
- **Smallest fix (needs a coordinator decision):**
  - **(a) Design change.** On re-enable, pass the row's own series as `keepSeriesId`. This is safe: on this path `repeatsAfter` is false, so that series has no grid date after this occurrence within its end. Its high-water mark is at or past that end, so it can never generate anything at or after P.
    - Restate I-1 so this case is allowed, for example "no date after a piece's high-water mark lies in two active pieces' ranges". The chain checker must use the same definition.
    - This keeps Dec 10 as S1's end (the "end date" the test names), and Dec 8 still opens as Daily.
  - **(b) Test change.** The flipped `chainContinues` can't be avoided by any design. Get the owner's agreement to narrow line 119 to the fields its message names: rule, `seriesId` and `seriesUntil`.

**2. Major: re-enabling deletes stored missed occurrences that are never regenerated (item 1)**
- **Evidence:**
  - Re-enable writes only the current row. It relies on `prepareOccurrences` (`TaskRepository.kt:51-52, 255-277`; ViewModel KDoc lines 52-54).
  - `prepareOccurrences` applies the catch-up floor `max(generated_through, today − 7)` (`TaskRepository.kt:94-99`).
  - With `clearChainFrom`, re-enable now deletes other pieces' unfinished rows from P onward. Before this plan it deleted nothing.
  - Split avoids exactly this problem: "No catch-up floor applies, so stored missed history is regenerated rather than dropped" (`TaskRepository.kt:311-312`).
- **Consequence:** suppose the user re-enables Dec 8 on Dec 30.
  - S2's stored missed Dec 13 and Dec 20 rows are deleted.
  - S3 only generates from Dec 23 onward.
  - That breaks U-1 and prompt 001 section 4 ("retain missed occurrences for review").
- **Smallest fix:**
  - When `clearChainFrom` returns pieces during re-enable, run split's step-6 generation with no floor: grid dates in `(max(A, P − 1), max(A, G*)]`, then set the high-water mark to that bound. Share one helper with split.
  - Add a host test with today at least P + 14 days.

**3. Minor: the chain checker's "date" is undefined**
- **Evidence:** R-4 and R-12 move the re-dated row to (N, A), and A can be before P. In the bug-2 fixture the Dec 10 row becomes due Dec 1.
- **Consequence:** in any fixture where an earlier piece has an unfinished row on A, "two unfinished rows on one date" flags a state the design deliberately allows.
- **Smallest fix:** key the checker by chain position, `max(occurrence_date, series start)` (R-7), consistent with the restated I-1 from finding 1.

**4. Minor: the re-enable confirmation is a reasonable but unrequested UX default**
- It guards a destructive replacement and reuses the existing FOLLOWING_ONLY path and string, so it is not overengineering.
- **Gap:** the docs list doesn't record it as an agent default awaiting the owner.
- **Smallest fix:** add it to P-22 as pending and list it in the PR's unresolved decisions.
- **Optional tidying:**
  - In `saveScopeChoice`, `initial.repeat == null` is already implied by `!repeatsAfter`.
  - The re-enable adoption candidates only need the one P-bounded chain query, because it already contains the rows `clearChainFrom` returns.

**5. Minor: collapsing in place can scroll the preview off screen (item 3)**
- **Evidence:** a stable `"due-toggle"` key keeps the item's identity, but LazyColumn anchors on the first visible item. If the user has scrolled so that due item 4..N is at the top, collapsing removes it and the list falls back to the same index. The toggle and preview end up above the viewport.
- **Why the plan's check misses it:** emulator check 1 uses 5 tasks, which fit on a Pixel 8 at 100% text, so this never happens there.
- **Smallest fix:**
  - After collapsing, scroll to the toggle if it isn't visible.
  - Add the check at 200% text or with 10 or more tasks.

**6. Minor: older Android may not show Monday first (item 5)**
- **Evidence:** minSdk is 26 (`libs.versions.toml:26`), so Android 8–13 are supported. The plan accepts possible Sunday-first behaviour there as "a limit", but the prompt's Monday-first rule has no version exception.
- **Note:** with minSdk 26, material3 always uses its `java.time` calendar model, so `WeekFields.of(locale)` is the only open question.
- **Smallest fix:**
  - Also run the device check on one API 26–33 image.
  - If `fw` is ignored there, report it in the PR as an unresolved limitation for the owner.
  - Key the `rememberSaveable` on the computed locale.

**7. Optional: `Locale.Builder().setLocale(base)` can throw**
- It throws `IllformedLocaleException` on legacy variants that aren't valid BCP 47.
- **Smallest fix:** fall back to the base locale on failure, and add a host test case.

## Checked and found sound
- **`clearChainFrom` on consistent data:** for split, stop and delete-following, the cut-back branch only applies when the row is a history row outside its own series' range. The resulting ranges don't overlap.
- **Completed rows:** they are never deleted.
- **Bug 1:** S2 is cut back to Dec 7, its Dec 13 and Dec 20 rows are deleted, and S3 generates Dec 9 to 20 once.
- **P-bounded adoption:** Dec 8 keeps its id, `completedAt`, edits, series and Daily. The only exception is the `seriesUntil` problem in finding 1.
- **R-3, R-9, R-11 and R-12:** the generation lower bounds are unchanged.
- **Items 3 and 4:** toggle only when N > 3, labels, the collapsed reset, and labels kept on category and Overdue rows all match the prompt wording.

## Gaps
- **Not read in full:** `RecurrenceReviewRegressionTest.kt` lines 86-114 (I assumed the edit at lines 91-98 is a "This occurrence" edit), the D031 result, the full text of R-11, C-13 and P-22, `WeeklyPlannerScreen` row rendering, and the `DueDatePickerDialog` body.
- **Material3 sources:** not available to read, because they are inside jars.
- **Not verified:**
  - that CMP 1.13.0 `DatePicker` builds its calendar model from `state.locale` (the plan's step 5a);
  - that Android's `WeekFields` honours `-u-fw-` below API 34.
- **Confidence on finding 1:** high. It depends on `Occurrence` keeping the default data-class `equals`.

## Next action
The coordinator decides finding 1: keep the row's own series on re-enable with a restated I-1, and get the owner's agreement to narrow line 119. The planner then amends the re-enable regeneration for finding 2 before implementation starts.

**Files:**
- c:\Users\mmiha\Programming\Dayflow\docs\tasks\2026-12-05-deadlines-recurrence\agents\030-planner-result.md
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\androidHostTest\kotlin\app\dayflow\data\RecurrenceReviewRegressionTest.kt
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\data\TaskRepository.kt
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\data\TaskDao.kt
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\task\Task.kt

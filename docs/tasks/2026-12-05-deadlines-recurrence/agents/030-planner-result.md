# Plan revision 003: prompt 002 (two recurrence fixes, three UX changes)

All five items have a root cause or design, an owner, tests and verification. No schema change and no migration v3 are needed. No material question remains. One API check comes before the date-picker work (step 5a), with a fallback that escalates to you rather than adding a custom picker.

Revision 002 stays in force except where this revision changes it. This is built on HEAD c66badd, `plans/002-final.md`, R-1 to R-14 and P-21/P-22. The red-test step (D031) is not repeated here.

## Root causes

**Bug 1: two tasks on Dec 13 and Dec 20.** I traced it through `TaskRepository.kt`:
1. The daily series S1 starts Dec 5; generation makes Dec 5 to 20, and Dec 8 is completed.
2. Editing Dec 6 "This and following" to weekly is a split (lines 314-345):
   - S1 now ends Dec 5, and its unfinished rows after Dec 6 are deleted;
   - a new weekly series S2 starts Dec 6 and generates Dec 13 and Dec 20;
   - the completed Dec 8 row is not on the weekly grid, so it stays in S1 as history, past S1's end.
3. Dec 8 now reports `repeatsAfter = false`:
   - its own next date (Dec 9) is after S1's end;
   - `chainContinues` only looks for pieces that start *after* Dec 8, and S2 started on Dec 6.
   
   So the editor shows Repeat None.
4. Setting Dec 8 to Daily goes through the re-enable branch (lines 255-277). It creates a daily series S3 in the same chain from Dec 8, and `prepareOccurrences` fills Dec 9 to 20.
5. S2 is still active, so Dec 13 and Dec 20 each get two rows. `UNIQUE(series_id, occurrence_date)` only stops duplicates within one series, not across the chain.

The defect: re-enabling (and, in the same way, split, stop and delete-following via `endLaterPieces`, line 380) only deals with pieces that start after P. P is the occurrence's position in the chain. A piece that started *before* P but still runs past it is never cut back.

**Bug 2 (R-14): Dec 8 changes from Daily to Weekly.**
1. After the stop, S1 ends on Dec 10.
2. Re-enabling from the Dec 10 row as weekly with due date Dec 1 gives anchor Dec 1 and position Dec 10.
3. Line 275 then adopts *every* completed row of the chain after the anchor that falls on the new grid. Dec 8 is Dec 1 + 7 days, so it is relinked into S3.

The defect: adoption is bounded by the anchor, when it should be bounded by the position.

## Design

### Item 1: one invariant for every chain

**I-1:** within a chain, the date ranges of the active pieces (`start_date` to `until_date`, open when null) never overlap. Generation already only inserts after `max(A, P − 1 day)` and up to `until`, so I-1 means no date can be generated twice in a chain. Database reopen and repeated generation can't break it, because it lives entirely in stored dates.

**How it is enforced.** A new helper, `clearChainFrom(chainId, P, keepSeriesId, keepRowId)`, runs inside the existing write transaction. It looks at every active piece Q of the chain (excluding `keepSeriesId`) whose end is null or on or after P:

| Piece Q | What happens to Q | Rows deleted |
| --- | --- | --- |
| Starts on or after P | Ended: `until = Q.anchor − 1 day`, the current "ended" convention | All unfinished rows, except `keepRowId` |
| Starts before P | Cut back: `until = P − 1 day` | Unfinished rows dated on or after P, except `keepRowId` |

- Completed rows are always kept.
- The helper returns the pieces as they were, which supplies the highest generation date for a split, and their completed rows from P onward, which are the adoption candidates.
- It replaces `endLaterPieces` in four places:
  - **split:** called after S is ended, with `keep = S`;
  - **stop:** `keep = S`;
  - **delete "This and following":** `keep = S`;
  - **re-enable:** `keepSeriesId = null` and `keepRowId = this row`. It runs before the new series is inserted.
- Pieces starting exactly at P are now covered too. The old test was `start > P`.

**Bug 1 result.** Re-enabling Dec 8 cuts S2 back to end on Dec 7 and deletes its unfinished Dec 13 and Dec 20. S3 then generates Dec 9 to 20 once. The schedule you set last wins from that occurrence onward, which matches U-2.

**Asking before replacement (UX default).** Re-enabling on such a row replaces later unfinished occurrences, so it should ask first. It reuses the existing "Changing the repeat changes this and the following occurrences." confirmation:
- A new field on `Occurrence`: `val chainActiveAfter: Boolean = false`. It is true when another active piece of the chain starts on or before P and has no end or ends on or after P.
- It is computed in the existing DAO join with a subquery, the same way as `chainContinues`. No column is added.
- `saveScopeChoice` returns `FOLLOWING_ONLY` when `!repeatsAfter && chainActiveAfter && initial.repeat == null && edited.repeat != null`.
- The editor still shows Repeat None for this row, so F-5 and C-7 are unchanged.
- The repository does not depend on the scope here; I-1 is enforced either way.

### Item 2 (R-14): never relink history before the position

`adoptCompleted` gains a lower bound P. A row is adopted only if:
- its date is on or after P, and after the anchor;
- it is on the new grid and within the new series' end;
- no existing row of the new series is on that date.

This applies to both split and re-enable. The re-enable candidates become the completed rows `clearChainFrom` returned, plus the completed rows of the chain dated on or after P (one DAO query with a P bound replaces `findCompletedInChainAfter(chain, anchor)`).

**Bug 2 result:**
- Dec 8 stays in S1 with its id, completion timestamp and individual edits.
- It still opens as Daily: its next date, Dec 9, is on or before S1's end. That end is cut back to Dec 9 by `clearChainFrom`, because P is Dec 10.

R-14 becomes a fix, not a follow-up.

### Item 3: "Show all N" and "Show fewer"

- **Rows** (`PlannerRows.kt`): `ShowAllDue(count)` becomes `DueTodayToggle(count, isExpanded)`. It keeps one stable key, `"due-toggle"`, so focus stays on the button when it flips.
- **When it shows:** only when more than 3 tasks are due today (more than `DUE_TODAY_PREVIEW`).
- **Labels:** "Show all N" while collapsed; "Show fewer" (new string `PlannerText.SHOW_FEWER`) while expanded.
- **Where the flag lives:** `toggleDueTodayExpanded` already exists. The flag is ViewModel state, so it survives the editor and rotation, and a date change still resets it (P-20).
- **Default:** when an applied due list has 3 or fewer tasks due today, the ViewModel resets the flag to collapsed. The next time there are more than 3, the three-row preview shows first.
- **Completing while expanded:** the header count comes from the list, so it updates when storage confirms. At 3 tasks the toggle disappears.

### Item 4: no "Due today" subtitle in Due-today overview rows

- `TaskRow` gains `showDueLabel: Boolean`, decided by a pure function `PlannerRow.showsDueLabel(): Boolean`:
  - `TaskItem`: true;
  - `DueItem` in Overdue: true;
  - `DueItem` in Due today: false.
- The section heading and count stay.
- With the label gone, the row is just checkbox plus title (minimum 52 dp), so it uses the freed space. The checkbox, the tap target and the notes indicator are unchanged.

### Item 5: calendar starts on Monday, locale formats unchanged

**Approach: the least invasive option, no custom calendar.**
- Material3's `DatePickerState` keeps a `locale: CalendarLocale`, which is `java.util.Locale` on Android. The grid's first day comes from `WeekFields.of(locale)`.
- Adding the Unicode extension `-u-fw-mon` to the device locale changes only the first day of the week. Month and weekday names, the selected-date headline and the date-entry pattern still come from the language and region, so en-US stays MM/DD/YYYY and en-GB stays DD/MM/YYYY.

**Pieces:**
- `commonMain` `planner/CalendarLocale.kt`: `@Composable internal expect fun rememberMondayFirstCalendarLocale(): CalendarLocale`.
- `androidMain` actual: `LocalConfiguration.current.locales[0]`, then `Locale.Builder().setLocale(base).setUnicodeLocaleKeyword("fw", "mon").build()`, remembered per base locale.
- `DueDatePickerDialog`, which both flows use, creates the state with `DatePickerState(locale = …, initialSelectedDateMillis = …)` instead of `rememberDatePickerState`.
- `rememberSaveable` with a small saver for the selected and displayed month millis and the display mode keeps rotation working as it does today.
- The UTC-millis conversion is unchanged, so the same calendar date round-trips.

**Step 5a check (first, before building on it).** Confirm in the pinned material3 (CMP 1.13.0) that `DatePicker` builds its calendar model from `state.locale`.
- If it does not, a custom wrapper (our own grid) would be needed. Stop and escalate to you instead of building it.

**Known uncertainty.** Older Android `java.time` (8 to 13) may ignore `-u-fw-`. In that case the picker falls back to the locale's default (today's behaviour), with no data risk. Android 16 is what gets verified. Record this as a limit, or check on an older emulator image if one is available.

## Ownership

**Default: one implementer, plus the test writer.**

| Role | Files |
| --- | --- |
| Implementer | `data/TaskRepository.kt`, `TaskDao.kt`, `TaskMapping.kt`, `task/Task.kt` (`chainActiveAfter`), `planner/EditorScope.kt`, `PlannerRows.kt`, `WeeklyPlannerScreen.kt`, `WeeklyPlannerViewModel.kt`, `PlannerText.kt`, `TaskEditorScreen.kt`, new `planner/CalendarLocale.kt` (commonMain), new `androidMain/.../planner/CalendarLocale.android.kt` |
| Test writer | `commonTest/**` (including `FakeTaskOperations`, where the new field defaults to false), `androidHostTest/**`, `androidDeviceTest/**` |
| Docs | Later, after the code joins |

**Optional split into two implementers** (this ownership is disjoint; three agents at most):
- **A (recurrence):** `data/**`, `task/**`, `planner/EditorScope.kt`.
- **B (UX):** the other planner files and `androidMain/.../planner`.
- Join: the full suite after both finish.

## Ordered steps

1. Recurrence fix: `clearChainFrom`, the P-bounded adoption, DAO queries (active pieces covering P onward; unfinished rows from P onward except one id; completed rows from P onward), the `chainActiveAfter` join and mapping, and `saveScopeChoice`. Steps 1 and 2 are independent of steps 3 to 5.
2. Remove the R-14 follow-up wording from the KDoc.
3. Overview toggle and the collapsed reset.
4. `showsDueLabel`.
5. Calendar locale: 5a API check, then the expect/actual pair and the saver.
6. Test writer: the tests below, plus D031's committed red tests turning green.
7. Docs, then emulator evidence, then the three required CI checks on the final head. Leave PR #18 open.

## Tests per item

**Item 1**
- `overlappingSeries` (D031).
- A chain checker in test support: active piece ranges don't overlap, and no chain has two unfinished rows on one date. Call it after every operation in `TaskSeriesChainTest`.
- Re-enable on a row inside another piece's range: one row on each of Dec 9 to 20, all daily.
- `prepareOccurrences` run twice, plus a database reopen: counts unchanged.
- Completed S2 rows from P onward on the new grid are adopted; off-grid ones are kept.
- Split, stop and delete-following from a row with an earlier piece still running past it: the invariant holds.
- A piece starting exactly at P is ended.
- `chainActiveAfter` is true for the stray Dec 8 row and false after the cut-back.
- `saveScopeChoice` gives `FOLLOWING_ONLY` for this re-enable, and the ViewModel shows the prompt.

**Item 2**
- `earlierHistoryChanges` (D031).
- Dec 8 keeps its id, `completedAt`, an individual title edit, its `seriesId` and Daily.
- R-9 still holds: a completed row from P onward on the new grid is adopted.
- No generation between the anchor and P when the anchor is before P.

**Item 3**
- `dueOverviewRows`:
  - 4 tasks collapsed: 3 items and the toggle (collapsed);
  - expanded: 4 items and "Show fewer";
  - 3 tasks: no toggle;
  - the key is stable in both states.
- ViewModel:
  - expanded, then one completed: count 3, no toggle, flag reset;
  - the flag survives opening and closing the editor;
  - a date change resets it.

**Item 4**
- `showsDueLabel` for all three row kinds.
- Device harness: the overview shows "Due today" only in its heading, while category rows still show it.

**Item 5**
- Host (Robolectric): the actual keeps language, country and script, and adds `fw=mon`.
- Existing millis round-trip tests stay.
- The device check is manual; the host JVM does not prove Android `java.time`.

## Emulator checks (emulator-5554, Android 16; capture screenshots)

1. Overview with 5 tasks due today:
   - collapsed (3 rows plus "Show all 5");
   - expanded ("Show fewer");
   - collapse again;
   - expand, then complete 2: the count drops to 3 and the toggle disappears;
   - no subtitle in Due-today rows, while category rows keep "Due today" and Overdue keeps its dated labels.
2. Bug 1 and bug 2 sequences through the UI:
   - the re-enable prompt appears;
   - one task per date on Dec 13 and Dec 20;
   - Dec 8 still opens as Daily after the restart;
   - force-stop and relaunch, then check again.
3. Pickers, with system locale en-US and then en-GB, for both the deadline and the first repeat date:
   - Monday is the first column;
   - text entry is MM/DD/YYYY (US) and DD/MM/YYYY (UK);
   - pick 11 Dec, save, reopen: still 11 Dec;
   - rotate with the picker open.

Spoken TalkBack stays deferred.

## Docs to update

- `DESIGN.md`: overview region (toggle, rows without the subtitle) and the editor date picker (Monday-first, locale formats).
- `V1_SPEC.md` milestone ACs:
  - overview: AC-23;
  - labels in the overview: AC-21;
  - pickers: AC-20 and AC-26;
  - recurrence: AC-28 to AC-30, adding re-enable replacing from P with a confirmation, history kept, and one task per date;
  - check the IDs against the file.
- `DECISIONS.md`:
  - P-21: items (1) overview and (4) date picker become owner-approved, with the date; the other items stay pending;
  - P-22: add I-1 and `clearChainFrom`, and mark R-14 fixed.
- `DATA_MODEL.md`: the chain invariant; no schema change.
- `ARCHITECTURE.md`: the calendar-locale expect/actual in androidMain and `Occurrence.chainActiveAfter`.
- `IMPLEMENTATION_PLAN.md`: status.
- Task `decisions.md`: record dispositions.

## Risks

- **Date picker API:** `DatePickerState(locale)` is experimental, and older Android versions may ignore `-u-fw-` (see 5a and the limit above).
- **Silent replacement:** re-enabling on a row inside another piece's range replaces later unfinished occurrences. The confirmation shows before this happens, and completed rows are never deleted.
- **Existing emulator data:** chains on the emulator from the earlier review may already overlap. v2 is unreleased, so there is no repair migration; clear that data for the checks.
- **Query cost:** one more join subquery per task read. Small, since it uses the indexed `chain_id`.

Material questions: none.

# dayflow-test-writer result — returned 2026-12-03T18:27:39Z (~90 min run, 67 tool uses)

Verbatim report (the `<result>` of the completion notification). The run was delayed several times
while it waited for Bash permission prompts.

---

No product defects found. I added 67 host tests (168 → 235), and all of them pass. Product code and `FakeTaskOperations` are unchanged, and the implementer's adapted tests are untouched.

## Commands (from `apps/mobile`, host tests only)
| Command | Exit | Result |
| --- | --- | --- |
| `./gradlew.bat :composeApp:testAndroidHostTest --tests 'app.dayflow.planner.*'` | 0 | 12 suites, 137 tests (70 before), 0 failures, 0 errors, 0 skipped |
| `./gradlew.bat :composeApp:testAndroidHostTest` | 0 | 20 suites, **235 tests** (baseline 168, +67), 0 failures, 0 errors, 0 skipped |

The full-suite results are timestamped 2026-12-03T18:24:52Z–18:25:06Z, under `composeApp/build/test-results/testAndroidHostTest/`. The new files add the same `ExperimentalCoroutinesApi` opt-in compiler warnings for `runCurrent` that the existing tests already produce. I did not run assemble, build or any adb command, and I touched no device or docs.

## Files and tests mapped to criteria
All new test files are in `C:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonTest\kotlin\app\dayflow\planner\`.

**`WeeklyPlannerCreationTest.kt` (8 tests)**
- 1.2: `addTaskOpensChooserWithoutOpeningEditorOrCallingRepository`, `everyCategoryCanBeChosen`
- 1.3: `choosingCategoryOpensCleanEditorForItInViewedWeekAndClosesChooser`, `choosingCategoryOnNextWeekOpensEditorInNextWeekAndSavesThere`
- 1.4: `dismissingChooserOpensNoEditorAndCreatesNothing`, `chooserDoesNotOpenWhileAnEditorIsOpen`
- 1.5: `headerPlusOpensEditorForItsCategoryWithoutChangingAnyExpansion`, `chooserPathAlsoLeavesExpansionUnchanged`

**`WeeklyPlannerExpansionTest.kt` (25 tests)**
- 3.2: `withoutChoicesEmptyCategoriesAreCollapsedAndPopulatedOnesExpanded`
- 3.3: `taskAddedFromOutsideExpandsCategoryWithoutRecordingChoice`, `lastTaskMovingToAnotherWeekCollapsesCategoryWithoutChoice`, `lastTaskMovingToAnotherCategoryCollapsesOldAndExpandsNew`
- PC-1 / A-13: `saveIntoUntouchedEmptyCategoryThenMovingItsOnlyTaskAwayCollapsesIt`, `saveIntoManuallyCollapsedCategoryExpandsItAndRevealsTheTask`
- 3.4: `manualCollapseSurvivesCompletionReopenOtherSavesAndSeeding`, `manuallyExpandedEmptyCategoryStaysExpandedWithOnlyItsHeader`, `toggleRecordsTheOppositeOfWhatIsShownEvenWhenItMatchesTheDefault`
- 3.5: `choicesSurviveOpeningAndClosingTheEditorAndChooser`, `choicesAreKeptPerWeekAcrossNavigation`, `newViewModelStartsWithDefaultsOnly`
- 3.6: `headersShowCountsFromStorageIncludingEmptyAndCollapsed`, `countsChangeOnlyWhenStorageEmits` (uses `changeGate` for the stalled completion, plus a failed reopen)
- 3.8: `unchangedEditIntoViewedWeekExpandsCategoryAndRevealsTask`, `editMovingTaskToCollapsedCategoryInSameWeekExpandsItAndRevealsTask`, `failedSaveSetsNoRevealAndKeepsChoices`
- 3.9: `saveToAnotherWeekLeavesViewedWeekAloneAndOffersShowForTheTask`, `editMovedToAnotherWeekAndCategoryCarriesTheSavedCategory`, `showSelectsTheWeekClearsTheChoiceThereAndRevealsOnceLoaded` (uses `gateWeek`: the reveal is set and the row index stays null until the week loads), `showForTheAlreadySelectedWeekStillExpandsAndReveals`
- 3.10: `revealIsClearedOnlyByAcknowledgingTheCurrentId` (also covers stale id and replacement), `revealSurvivesLaterEmissionsUntilHandled`, `selectingAnotherWeekDropsThePendingReveal`, `reselectingTheViewedWeekKeepsThePendingReveal`

**`WeeklyPlannerValidationFocusTest.kt` (12 tests)**
- 4.1: `blankTitleWithLongNotesRequestsTitleFocusWithoutSavingAndKeepsContent`, `whitespaceTitleRequestsTitleFocusAndKeepsTheTypedText`
- 4.2: `notesOverLimitAloneRequestsNotesFocus`, `titleAndNotesErrorsRequestTitleFocus`, `repositoryRejectionRequestsFocusOnTheFirstRejectedField`, `categoryUnknownRejectionRequestsCategoryFocusAndShowsCategoryError`, `rejectedEditRequestsFocusToo`
- 4.3: `everyFailedSaveIssuesANewRequestIdEvenForTheSameField`, `acknowledgingClearsOnlyTheCurrentRequest`, `successfulSaveIssuesNoRequest`, `storageErrorIssuesNoRequest`, `missingTaskIssuesNoRequest`

**`WeeklyPlannerEditorWeekControlsTest.kt` (4 tests), criterion 2.3**
- `weekControlsStartClosedInEveryNewEditor`
- `changeIsNotAnUnsavedChange`
- `arrowsMoveTheEditorWeekOneWeekPerTap` (crosses the year boundary)
- `changeAndArrowsAreIgnoredWhileSaving`

**`PlannerRowsTest.kt` (11 tests)**
- 3.1 and 3.11: `emptyWeekHasOneEmptyWeekRowThenSixCollapsedHeadersInCatalogOrder`, `expandedCategoriesListTheirTasksDirectlyUnderTheirHeaderAndEmptyOnesAddNoRows`, `collapsedCategoryContributesOnlyItsHeaderWithItsCounts`, `manuallyExpandedEmptyCategoryShowsOnlyItsHeader`
- Counts: `headersCountCompletedAndTotalTasksPerCategory`
- D-15 order: `tasksInsideAGroupFollowDisplayOrder`
- `rowKeysAreUniqueWithinAWeek`: guards against the list crashing on duplicate keys
- `rowIndexOf`: `rowIndexOfFindsTheTaskRow`, `rowIndexOfIsNullForCollapsedOrAbsentTasks`
- Screen's view of state: `stateRowsAreEmptyUntilTheWeekLoads`, `stateRowsUseOnlyTheSelectedWeeksChoices`

**Extended files**
- `PlannerTextTest.kt` (+4, for 3.7 and the 1.5 label): `headerCountShowsCompletedOverTotal`, `headerLabelSpeaksCategoryAndCountInWords`, `headerExpansionStateAndActionDescribeTheCurrentStateAndWhatATapDoes`, `headerAddButtonNamesItsCategory`
- `WeekLabelsTest.kt` (+3, for 5.2):
  - `displayRangeKeepsEachDateTogetherWithNoBreakSpaces` checks exact strings for within-month, month boundary, year boundary and January.
  - `displayRangeAllowsOneBreakOnlyAfterTheDashAndOtherwiseMatchesTheRange` checks 120 consecutive weeks. Each display string has exactly one ordinary space, it comes right after the dash, and the text otherwise matches `formatWeekRange`.
  - `plainRangeKeepsOrdinarySpaces`
- `C:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\androidHostTest\kotlin\app\dayflow\planner\WeeklyPlannerRepositoryIntegrationTest.kt` (PC-9; I added assertions to the two existing tests, so the count is still 2):
  - After a real Room save, the pending reveal holds the stored task's id. It is still there once the emission arrives, the category is expanded and the row index is non-null.
  - A save to another week sets no reveal, and the `SavedToWeek` message carries the task id and category.
  - Straight after Show, inside the same main-thread block, the reveal is set and the row index is null. Once the week loads, the same reveal is there, the category is expanded with no recorded choice, and the row index is non-null.

## Do the tests catch the defects they target?
I could not change product code in the shared checkout, so I ran mutations in a throwaway copy of `apps/mobile` in the scratchpad and deleted it afterwards. Each run used the planner suite of 137 tests:
- **Run A, 15 failed.** Mutations:
  - Restored the superseded A-04 behaviour (save and Show record "expanded"). This was caught by 8 tests, including both PC-1 tests and the integration test.
  - Kept the reveal when the week changes.
  - Removed the chooser's editor guard.
  - Removed the week controls' saving guard.
  - Kept the focus request when a save starts.
  - Gave every focus request the same id.
- **Run B, 15 failed.** Mutations:
  - Show applied before the week is selected.
  - Header plus clears the category's choice.
  - Completion counts updated before storage confirms.
  - Collapsed categories still listing their tasks.
  - The display range using an ordinary space before the dash.
- **Run C, 11 failed.** Mutations:
  - `rowIndexOf` returning -1 instead of null (isolated here because Run B masked it).
  - Focus order reversed.
  - Reveal acknowledgement ignoring the id.
  - No empty-week row.

The implementer's adapted tests caught none of the Run A mutations.

## What I could not test at host level
These need the emulator walkthrough, or code review where noted:
- **Category-first creation:** the floating button's icon and label (1.1); how the sheet renders, its icons, scrolling in landscape at 200% text, and dismissal by scrim, swipe or Back (1.2, 1.4); that the header plus is a separate touch target from the toggle (1.5). For 1.6 the only check is that a category-less editor no longer compiles.
- **Editor:** dropdown menu rendering and semantics (2.1), field order (2.2), the week row layout (2.3), and Save/Cancel staying visible with the keyboard open (2.4).
- **Weekly list:**
  - Rotation keeping state and force-stop resetting it (3.5).
  - Header semantics: heading, state description and click label (3.7, PC-10).
  - The actual scroll, and the row ending up fully visible above the floating button (3.8–3.10). That logic lives in the composable and can't be tested without a Compose UI test library, which U-05 rules out.
  - Spacing (3.11).
- **Validation:** scrolling the field into view, input focus and the keyboard (4.1); error semantics (4.4). A CATEGORY focus request can only be checked by host test and code review, because it can't be produced on a device (PC-5).
- **Week navigation:** icon button rendering (5.1) and header layout at 200% text, landscape and dark theme (5.3).
- **Line breaking:** 5.2 checks the string structure, not how Android actually wraps it.

**One design note, not a defect:** a pending reveal stays until it is acknowledged, the week changes or a newer one replaces it (plan 003 item 2). So if the user collapsed the target category before the screen handled the reveal, the list would scroll later, when that category is expanded again. That window is a frame or two, so the risk is low, and it can only be checked on screen.

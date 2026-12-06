All five fixes are in and the main sources compile, but I did not run any tests: the commonTest call sites below no longer compile and I left them to you.

**Files changed** (all in `lists/ui/`): `ListsText.kt`, `ListsUiState.kt`, `ListsViewModel.kt`, `TripScreen.kt`, `ListDetailScreen.kt`, `ListDialogs.kt`.

**E1:** `TripScreen` and `ListDetailScreen` now have `@OptIn(ExperimentalLayoutApi::class)`. Inside `PinnedBottom`, the `EntryField` always shows. The trip's phase buttons, and the "Start shopping trip"/"Start checklist" button, show only when `!WindowInsets.isImeVisible`, so they come back when the keyboard closes. No other layout changes.

**Exact signatures:**
- `ListsText.preparingRowLabel(title: String, skipped: Boolean, isExtra: Boolean, isBought: Boolean, kind: ListKind): String`. It adds ", bought" (Shopping list) or ", done" (Checklist) when `isBought && !skipped`.
- `DeleteListConfirmation(listId: ListId, name: String, hasTrip: Boolean, kind: ListKind)`
- `ListsText.deleteListMessage(name: String, hasTrip: Boolean, kind: ListKind): String`. Only a List gets " Scheduled tasks stay in your planner."

**Finding 4:** `IllegalArgumentException` now clears the guard and posts no message in `perform`, `addItem`, `addExtra`, `schedule` and `runImport`. I included `runImport` because it also turned every exception into `WriteFailed`. In `schedule`, the sheet still closes on that error, with no message. Dialog failures still show inline.

**Finding 7:** if the item already has a write in flight and the request came from this sheet, the sheet's `isBusy` goes back to false.

**Compile:** `.\gradlew.bat :composeApp:compileAndroidMain :androidApp:compileDebugKotlin` succeeded. I did not compile the test sources or run any tests.

**Test call sites that no longer compile** (not edited, as the brief says):
- `commonTest/.../lists/ui/ListsRowsTest.kt:323`, `preparingRowLabel` with the old parameters
- `ListsRowsTest.kt:344-346`, `deleteListMessage` without `kind`
- `ListsViewModelTest.kt:175`, `DeleteListConfirmation` without `kind`

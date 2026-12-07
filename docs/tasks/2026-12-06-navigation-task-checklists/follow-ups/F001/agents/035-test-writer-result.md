All six `later.size >= 3` assertions are now exact checks on the later rows' due dates, and the fixture produces the expected dates: 2026-12-18, 2026-12-25, 2027-01-01 and 2027-01-08.

**Diff summary** (`C:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\androidHostTest\kotlin\app\dayflow\data\TaskSplitContentUnitTest.kt` only):
- I added `private val laterDates = dates("2026-12-18", "2026-12-25", "2027-01-01", "2027-01-08")` after `template`, with a one-line comment.
- At lines 137, 170, 199, 232, 265 and 292, each size check became `assertEquals(laterDates, later.map { it.dueDate }, "the occurrences after the split, regenerated and generated")`. The line numbers moved by three because of the added lines.
- Every other assertion is unchanged. `git diff --no-index` failed on a Windows `nul` path, so that is a manual summary, not a diff.

**Command:** `./gradlew :composeApp:testAndroidHostTest --console=plain --tests 'app.dayflow.data.TaskSplitContentUnitTest'`, run from `apps/mobile`.

**Result:** exit 0, `BUILD SUCCESSFUL in 18s`. The suite XML reads `tests="6" skipped="0" failures="0" errors="0"`.

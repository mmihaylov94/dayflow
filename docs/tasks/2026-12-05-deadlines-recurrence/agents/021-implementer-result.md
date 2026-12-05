R-11 is in and the compile-only check passed. No tests were run.

**Changed path:** `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\data\TaskRepository.kt`, in the branch that adds a repeat to a task that doesn't currently repeat, plus the `editTask` KDoc. There is no schema change: 2.json kept identity hash `00082b7445d88d81d02f0982c07b7168`.

**Behaviour**
- **Task that already had a series:** when the occurrence's original date is D and the new anchor is A, the new series' high-water mark (`generated_through`) is set to `max(A, D − 1 day)`. It used to be A.
  - Since generation only fills dates after the high-water mark, nothing is generated in (A, D) when A < D. D itself is still generated if it falls on the new grid, as R-3 does for split.
  - When A ≥ D, the result is A, as before.
- **Task that never had a series:** unchanged (high-water mark = A).
- R-9 adoption, the chain inheritance and start = anchor are unchanged.
- If the moved row lands beside an old row on A, that stays R-6 behaviour.

**Check**
- Command, from `c:\Users\mmiha\Programming\Dayflow\apps\mobile`: `./gradlew :composeApp:checkSharedSources :composeApp:compileAndroidMain :androidApp:compileDebugKotlin --console=plain`
- Result: exit 0, BUILD SUCCESSFUL in 21s, no Kotlin errors or warnings.
- Log: `C:\Users\mmiha\AppData\Local\Temp\claude\s\240966519144\scratchpad\d021-compile.log`

**Not run:** host and device tests, test-source compilation, and anything on a device. R-11 has no test yet: one should check that re-enabling with A < D generates nothing in (A, D).

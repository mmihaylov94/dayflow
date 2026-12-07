S1 is closed. The docs are accurate except for one cited evidence file that doesn't exist yet. I had no shell, so I read the files as they are in the worktree rather than diffing the two commits, and every test result is as W-test reported it.

**S1: closed.**
- `tearDown` now waits for every ViewModel scope to finish before closing the databases (`WeeklyPlannerRepositoryIntegrationTest.kt:65–67`, using the helper at `:71`).
- Every database close is now preceded by `scope.stop()`: lines 125–126, 166–167, 200–201 and 324–325. The two ViewModels that are never closed inside a test (`:224`, `:342`) are stopped in `tearDown`.
- The fixed 300 ms delay is gone. The test now waits until the editor has closed and the saved message is set (`:322`), which happens only after storage returns, so it is a stronger wait.
- I found no assertion removed or loosened, for example at `:318–319` and `:347–349`.

**Docs: one finding to fix.**
- **The AC-TF44 device claim cites a missing file.** The row (`V1_SPEC.md:313`) points to `follow-ups/F002/evidence/002-device-verification.md`, which doesn't exist. `follow-ups/F002/evidence/` holds only `device/g00` to `g08` screenshots. 047 noted the file wasn't there when the row was written. Write that record before delivery, or point the reference at what exists.
- **Otherwise the docs match the code:**
  - The D-67 sentence (`DECISIONS.md:75`) has the right base (the deadline moved k weeks, or S when undated), the right Dec 18 / Dec 24 / Dec 11 / Dec 25 outcomes, the right error messages, and names `splitsRecurringSeries`.
  - P-34 item (28) (`:108`) describes S2 accurately as left to you.
  - The status line (`V1_SPEC.md:258`) and the "AC-TF1 to AC-TF44" ranges (`:256`, `:317`) are updated.
  - AC-TF44 claims only the Dec 18 case on the device and says the refusals are host-tested.

**Nits (optional):**
- AC-TF44 says "an explicit reminder is measured…". The code measures any reminder changed in the save, including a time-only change whose date moves with the row. "A reminder changed in this save" would be exact.
- The sentence added to the Recurring tasks row (`V1_SPEC.md:127`) names only the moved deadline and leaves out "or from S when undated". D-67 and AC-TF44 both include it.

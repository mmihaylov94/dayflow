**Gate: code approved; docs need one phrase fixed first. Changes required.** If the docs are changed to exactly the text in item 1 (option A), or the evidence is added (option B), the gate is approved with no further review needed. The rest of the applied docs diff is accurate.

## What matches
- **Draft and modifications:** the patch matches `agents/011-docs-result.md` plus M1–M4 and M6–M7 in `evidence/004-docs-patch-modifications.md`.
- **My D1–D3 corrections:** all three are applied word for word:
  - D-30 now says "returns the row to rest and opens the dialog".
  - V1_SPEC 1c now says "filled Delete button in the app's primary colour".
  - The ARCHITECTURE `pendingDeletion` lifetime wording is applied as given.
- **Counts and lint:** the 292 tests and "two expected warnings" (README:86 and IMPLEMENTATION_PLAN "Verified (deletion)") match D015. `checkSharedSources` really runs as part of `build`, because `composeApp/build.gradle.kts` makes every compile and `check` depend on it.
- **"or a cancelled drag" (V1_SPEC 1a):** accurate. In `SwipeActionRow`, a cancelled drag only animates back to rest and fires no action. On the device, edge drags taken by system Back fired nothing (evidence 006).
- **Emulator status lines:** ARCHITECTURE:3, README:5 and IMPLEMENTATION_PLAN:3 are each supported by evidence 003 and 006 (Pixel 8, Android 16, 2026-12-04).
- **"Verified on emulator (deletion)" bullet:** these items match the evidence:
  - From evidence 003, which 006 explicitly keeps because that code didn't change: the trash button, the dialog, the colours, Cancel/Back/outside, and the blank-title editor delete.
  - From evidence 006: short, fast and abandoned drags, vertical scrolling, row and checkbox taps, the completed-task swipe, the dialog surviving rotation, offline restart persistence, and the screen-edge Back limit.
- **"Not verified (deletion)" bullet:** matches 006's "Not run on device" list.
- **Everything else** (D-30, P-15, DATA_MODEL, AC-09, AC-16, README:137, CLAUDE.md) is accurate against the final code. P-15 C8 ("physical; left-to-right layout only") stays accurate with the F6 remainder deferred.

## Findings
1. **Should-fix (accuracy of what was verified): "both swipe directions and their reveals".** `docs/IMPLEMENTATION_PLAN.md`, "Verified on emulator (deletion…)" bullet.
   - The trash and checkmark reveals were only recorded in evidence 003, on the pre-repair build. Evidence 006 records swipe directions and results on the repaired build, but no reveal.
   - 006's list of things carried over from 003 doesn't include reveals, and in D016 I said swipe evidence had to be repeated because the gesture code was replaced.
   - The risk that something actually broke is negligible: the reveal drawing didn't change, and `absoluteOffset` behaves the same as before in left-to-right layouts. But as written, the bullet claims something 006 didn't record. Fix it one of two ways:
     - **Option A (text):** replace "both swipe directions and their reveals;" with "both swipe directions (the trash and checkmark reveals were recorded on the pre-repair build; the repair did not change how they are drawn);"
     - **Option B (evidence):** if a screenshot from the repaired-build session in `.dayflow/ui-deletion/` shows a reveal during a held drag, add that row to evidence 006 and keep the docs text as it is.

2. **Optional (completeness).** In the same file's "Not verified (deletion)" bullet, append: " The brief lock on a deleted row before the list updates (P-15 C6) was too short to observe on the device and is host-tested only." This matches row 22 of evidence 006.

## Code
- **Approved.** D015 passed on b7341966 (`build` exit 0, 292 host tests with 0 failures, lint 0 errors and the 2 expected warnings, fingerprint unchanged), and the post-repair emulator run in evidence 006 passed.
- **F6 deferral accepted.** The leftover issue can't be seen in a left-to-right-only app. The `SwipeActionRow` KDoc line "physical in every layout direction" still says more than the code does. It's recorded as deferred, not fixed.

## Remaining evidence gaps
None of these block the gate; they are already disclosed in the docs:
- The failure and Retry paths are host-tested only.
- There has been no TalkBack or large-text pass on the new controls.
- The swipes have no screen-reader action.

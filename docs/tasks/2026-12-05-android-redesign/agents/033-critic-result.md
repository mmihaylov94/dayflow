**Outcome**

There are no blockers, but four major findings should be fixed before W-impl is dispatched. Each fix is a small edit to the plan text. The plan covers every requirement in prompt 003: Retry for load, save, delete and completion; the Notes and Category cases; RTL; TalkBack left pending; PR, CI and no merge. The weak spots are in what the V1 and V2 assertions actually prove.

The harness approach is sound:
- `App(tasks, backHandler)` accepts the fake (`App.kt:25`).
- `checkSharedSources` skips `android*` source sets (`build.gradle.kts:108`).
- `FakeTaskOperations` already has every control the plan names, including `scriptedRejections` returning `TaskInputRejected`.
- `CategoryUnknown` produces "Choose a category." (`PlannerText.kt:93`).
- The editor brings the error into view after focus (`TaskEditorScreen.kt:157-164`).

Wiring `check` to assemble the device-test APK is acceptable. It is optional and keeps the harness from going stale, but it means the required `Android checks` job now also compiles all of `commonTest` for Android. Local `build` has to pass before the push. The production APK cannot contain the test code because it lives only in the device-test source set and APK.

**Findings**

1. **Major: V1, focus and visibility are proven by construction, not by the app.**
   - Evidence: in V1 the test taps Notes, enters the text, then taps Save. Notes is already focused when Save is tapped, and after the text replacement the cursor sits at the end, right next to the error. So "Notes is focused" and "the error is completely visible" would pass even if `focusRequestFor` and the bring-into-view at `TaskEditorScreen.kt:157-164` did nothing.
   - Consequence: the prompt's "verify focus" and "the complete visible error" for Notes are not really tested. The hardest geometry (moving from the top of a field about 10,001 characters tall to its error) is never exercised.
   - Smallest fix: enter the 10,001 characters, then tap Title. Both fields are editable, so Gboard stays open. Then tap Save and assert that focus moves to Notes and the error is completely visible. V2 already uses this "keyboard open on Title" pattern.

2. **Major: V1, the `input tap` on Save does not prove Save is reachable.**
   - Evidence: the plan expects the second Save "keeps `createCalls == 0` and the error". Notes over the limit are rejected before any repository call, so a tap swallowed by Gboard gives exactly the same result.
   - Consequence: "reachable Save" for the Notes case is unproven. Only Cancel is proven, because the discard dialog opens.
   - Smallest fix: make the tap's effect visible. Move focus to Title (Gboard open), send the `input tap` to Save, then assert focus returns to Notes and the error is visible again. This combines naturally with finding 1. Another option is to trim the notes to 10,000 characters, tap Save with `input tap`, and expect `createCalls == 1` and the editor to close.

3. **Major: V2, "with Gboard open" can end up quietly unmet.**
   - Evidence: the Category field is `readOnly = true` (`TaskEditorScreen.kt:534`). The plan expects Gboard to close when focus moves there, and only records the keyboard state afterwards. Its geometry check switches to the navigation inset when the keyboard is closed, and it does not wait for the keyboard animation to finish before measuring or taking the screenshot.
   - Consequence: the Category result may be measured with the keyboard closed or halfway through closing, and then reported as "with Gboard open". That is weaker than the owner's text and could be flaky.
   - Smallest fix:
     - Assert that the keyboard is visible right before the Save tap.
     - Poll until the keyboard inset stops changing before any bounds check or screenshot.
     - If the keyboard closed, say in the evidence and on the PR that "Gboard open" was true when Save was tapped, and that the screen after the rejection has the keyboard closed because the field is read-only. Mark this as an interpretation for the owner, not a pass.
     - Optional: tap Title to reopen Gboard and confirm Cancel and Save still work with real taps.

4. **Major: no rule for what happens when an acceptance assertion fails (all of steps 4 and 5).**
   - Evidence: step 6 has a fallback only for RTL. Nothing says what to do if R or V fails, for example if the Notes error is not completely visible at 200% in landscape.
   - Consequence: an implementer could loosen assertions until the tests pass (as V2 already does by recording instead of asserting), or start an unplanned product fix. The prompt says to record failures.
   - Smallest fix: add one rule. Never weaken an assertion. Record the failure with its screenshot and bounds log in `012-p003-device.md` and on the PR. Treat any product fix as a separate decision with its own regression test and review, or leave it to the owner.

5. **Minor: build setup and host fidelity details (step 1, C3).**
   - The short form `withDeviceTest { instrumentationRunner = … }` probably cannot set the source-set tree. The documented form for the KMP library plugin is `withDeviceTestBuilder { sourceSetTreeName = "test" }.configure { … }`. I have not verified this for AGP 9.4.1.
   - C3 compares the window settings but not the test APK's `targetSdk`. Production targets 36, and the test APK's default may differ.
   - Fix: set or check `targetSdk` 36 for the device test, and log `applicationInfo.targetSdkVersion` in the evidence.

6. **Minor: the "completely visible" bounds can be tighter (V1 and V2).**
   - The editor has a pinned top bar (`TaskEditorScreen.kt:193-207`, `EditorTopBar` at 379). At 200% that bar is tall, so "top at or below the status-bar inset" is a weak lower bound.
   - Fix: use the bottom of the editor top bar's node as `minTopPx`. Look up the error text in the unmerged tree; in the merged tree it belongs to the very tall Notes field node.

7. **Minor: R5 does not fully check that data is preserved.**
   - R1 and R4 compare whole `Task` values, but R5 only checks that A is completed.
   - Fix: assert the stored A equals the seeded A except for `completedAt` and `updatedAt`.

8. **Minor: publication step (section 6).**
   - AGENTS.md requires returning the open PR to draft before publishing new work, and only marking it ready after checks pass on the new head. The plan goes straight from push to CI to comment.
   - Fix: add "return PR #17 to draft before pushing".

9. **Minor (overengineering): optional extras in the plan.**
   - The optional W-tests parallel split adds little: the build setup is unconfirmed and the support interface is unproven until it compiles. Use one implementer.
   - The "optional" `supportsRtl="false"` line is a change to the production manifest. Decide it up front instead of leaving it to the implementer.
   - The R8 dex string search on the release APK can falsely pass if names are obfuscated. Checking the debug APK is enough.

**Gaps (not verified within budget)**
- The exact AGP 9.4.1 device-test setup and task names, and whether `kotlin-test` picks up JUnit for the device tests.
- Whether Gboard really closes when the read-only Category field takes focus.
- Whether Compose's test clock affects how long the 10 s snackbar stays up in R4b and R5.
- I did not read `MainActivity.kt`, the manifests, the ViewModel save, delete and snackbar Retry paths (only `retryLoading`), what the editor's bottom bar contains (I assume Cancel and Save, from lines 211 and 419), `decisions.md`, or the full text of P-16 and C8 in `docs/DECISIONS.md` (only the matching line numbers).

**Next action**

The coordinator records dispositions. Then amend V1 and V2 for findings 1–3, add the failure rule from finding 4, and fold in the minor fixes as accepted before dispatching W-impl.

Key files:
- c:\Users\mmiha\Programming\Dayflow\docs\tasks\2026-12-05-android-redesign\agents\032-planner-result.md
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\TaskEditorScreen.kt
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonTest\kotlin\app\dayflow\testing\FakeTaskOperations.kt
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\build.gradle.kts

Assignment: D038, dayflow-docs-updater, W-docs, replacement (prior runtime a6e079a5101a3e6dc belongs to an earlier session), phase verify, READ-ONLY DRAFT (prompt 003).
Goal: Return an exact proposed patch (old → new text). Do not edit the working tree. The docs must match the verified result of prompt 003:
- A committed test-only device acceptance harness (composeApp androidDeviceTest; FakeTaskOperations; host activity; `check` compiles the APK, but CI does not run it). This replaces "no UI-test dependency" in docs/IMPLEMENTATION_PLAN.md:56.
- Retry verified on the Pixel 8 emulator (Android 16) for load, save (create and edit), delete (editor and list) and completion.
- Notes and Category validation verified at 200% text in landscape with Gboard. Category caveat: Gboard was open when Save was tapped, but it closes when focus moves to the read-only Category field. This is an interpretation for the owner.
- RTL: Dayflow stays left-to-right under the per-app Arabic locale and system Force RTL (P3-9). P-15 C8 was confirmed by the owner in prompt 003.
- Spoken TalkBack is still outstanding (owner, manual).
Files to inspect: docs/DECISIONS.md (D-31 line 39; P-15 C8 line 51; P-16), docs/DESIGN.md line 5, docs/IMPLEMENTATION_PLAN.md (lines 48, 52, 55, 56), docs/V1_SPEC.md (any "not verified on device" notes), README.md (add how to build and run the harness on a named emulator: assemble task, APK path apps/mobile/composeApp/build/outputs/apk/androidTest/composeApp-androidTest.apk, test package app.dayflow.composeapp.test, `adb -s <serial> shell am instrument -w -r -e class app.dayflow.acceptance.<Class> app.dayflow.composeapp.test/androidx.test.runner.AndroidJUnitRunner`, the V-test preconditions font 2.0, landscape and Gboard), docs/CI.md "Checks" (build compiles but does not run the device tests), docs/ARCHITECTURE.md if it lists source sets.
Read for facts: agents/034-implementer-result.md, agents/035-test-writer-result.md, decisions.md P3-0 to P3-9, the diff (`git diff 8d9b8ea -- apps/mobile` plus untracked androidDeviceTest).
Keep the docs concise. Do not claim TalkBack, a taller keyboard or anything else not run.
Ownership: READ ONLY. Checks: NO COMMANDS except read-only git.
Return: outcome and the exact patch per file, with a short reason each.

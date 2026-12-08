F002 review closure (D036). This resumes your D032 review. Repair round 1 of 2 is complete, and the content fingerprint is now 897da6e9… (`follow-ups/F002/evidence/003-closure-manifest.json`).

Dispositions: `follow-ups/F002/decisions/001-review-dispositions.md`. What changed:
- **Implementer (D033, `agents/033-implementer-repair1-result.md`):**
  - Any `ACTION_POINTER_DOWN` in a picker window now cancels, sends a synthesised `ACTION_CANCEL` and swallows until the final up or cancel. A new down resets it.
  - The after-delivery check, the refused-start flag and `isTracking` are removed.
  - KDoc fixes (Nit 7) and the per-device note (Nit 8).
  - Files: `WindowGestureGuard.android.kt`, `WindowGestureGuard.kt`, `PlannerGestures.kt`.
- **Test writer (D034, `agents/034-test-writer-repair1-result.md`):**
  - Recovery swipes and mid-move no-tint checks now use real input.
  - The top-inset test is renamed.
  - New tests: 2 date-dialog resting-finger tests, 2 `rule_` pins plus a one-finger row-tap control, and real-path handle drag and tap controls.
  - `PickerWindowGuardAcceptanceTest` passes 44/44 on API 36 and API 26. `GestureGuard`, `PlannerShortcuts` and `DateCalendar` pass on both, and `WeekPickerSemantics` passes on 36. Raw outputs: `follow-ups/F002/evidence/repair1/`.
  - Mutation with the hook disabled: 30/44 fail. All 13 controls pass, and so does `dateCalendar_fingerRestingOnBackdrop_…_finger1LiftsFirst`, because the dialog doesn't dismiss on a pointer-up when the backdrop finger lifts first. Its `finger0LiftsFirst` twin fails.
  - The handle tap dismisses an expanded sheet. This is Material3's clickable handle, and it is the same with the hook disabled.
- **Docs (D035):** V1_SPEC AC-TF63, DECISIONS D-74 and P-34 (35) (resolved) and (36), ARCHITECTURE, DESIGN and CLAUDE.md.
- **Coordinator:** gesture Back (Minor 4) will be checked manually in the after walk. It is not yet done.
- Host tests passed 1823/0, with `checkSharedSources` and `assembleDebug`, on the D033 code.

Please confirm closure of each finding (1-8) against the current code and tests, and check the docs for accuracy against the code. Report any new Blocker, Major or Minor finding with evidence. Read-only. Keep it bounded to the changed content.

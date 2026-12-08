<!-- Saved by the coordinator verbatim from the agent's completion notification. HTML entities decoded. -->
I applied the F001 documentation edits to six files. I did not read `prompt.md`, `plan.md`, `evidence/002-before-after.md` or the `DateCalendar.kt` code, and I took behaviour from the dispositions, `018`/`021` and the `PlannerGestures.kt` KDoc. I changed no code and ran no checks.

**Files changed**
- **`c:\Users\mmiha\Programming\Dayflow\docs\V1_SPEC.md`**
  - The task-flows heading, the status line, the status ranges and the release boundary now run to AC-TF63 and D-74.
  - **AC-TF62 (D)** is new: an edge-zone drag never swipes, and once past slop it cancels the tap of the control it started on. A stationary tap still works and system Back is untouched.
  - **AC-TF63 (D)** is new, with three parts:
    - A second finger in the guarded area cancels the swipe, clears the cue at once and makes the rest of the gesture inert until every finger lifts. The next one-finger gesture works.
    - The scrims and a sheet's top inset strip are not covered. The corrected consequence wording is included.
    - Any multi-finger gesture whose first finger rests on a shortcut surface is inert, including two-finger taps and scrolls.
- **`c:\Users\mmiha\Programming\Dayflow\docs\DECISIONS.md`**
  - **D-74, "Gesture guard (follow-up F001 on PR #25)"** is added after D-73. It states the edge-zone and second-pointer rules, the covered and uncovered areas, and the prototype difference as the owner's F001 instruction. The prototype only ends tracking on a second contact and lets the second finger's click through before slop.
  - **P-34 (35) and (36)** are added, pending owner review. (35) is the uncovered scrims and top inset strip. (36) is the inertness of multi-finger gestures on shortcut surfaces.
  - The D-74 evidence cell says it was checked on an emulator (API 36, gesture navigation). It says it was not checked on a physical device or with spoken TalkBack.
- **`c:\Users\mmiha\Programming\Dayflow\docs\DESIGN.md`**
  - Extended the "Week, month and subtask swipes" row with the edge and second-finger rules.
  - Extended device checklist item 10 with the new checks. It includes a second finger on a scrim as a not-covered case.
- **`c:\Users\mmiha\Programming\Dayflow\docs\ARCHITECTURE.md`**
  - The heading now reads "D-70 to D-74".
  - The "Gestures and subtask removal" bullet now covers `ShortcutGestureGuard`, `rememberShortcutGestureGuard`, `LocalShortcutGestureGuard` and `Modifier.shortcutGestureGuard`.
  - It also names the install points:
    - the `Box` in `App`;
    - the handle and content of the picker and chooser sheets;
    - the `DatePickerDialog` modifier.
  - It states the Initial-pass role and `begin(pointer, onCancel)`.
  - It says why the guard is not on the sheet's `modifier`. Material3 places that modifier before the sheet's anchored-drag offset.
- **`c:\Users\mmiha\Programming\Dayflow\README.md`** and **`c:\Users\mmiha\Programming\Dayflow\CLAUDE.md`**
  - One clause each: "with a gesture guard for edge-zone and second-finger drags (D-74)".

**Not changed**
- **`AGENTS.md`:** it is scope guidance, and the D-70 to D-73 sentence there is enough.
- **`ROADMAP.md`:** it names the fourth change by decision range and does not list gesture details.
- **AC-TF46 and AC-TF55:** their edge-zone wording ("ignored") does not conflict with AC-TF62. AC-TF62 adds the tap cancellation on top.

**Code and docs mismatch**
- The date-calendar edge zone is disabled, as before. AC-TF62 says "the window edge" and does not mention that exception. AC-TF46 and D-70 already scope the edge zone to full-width windows.

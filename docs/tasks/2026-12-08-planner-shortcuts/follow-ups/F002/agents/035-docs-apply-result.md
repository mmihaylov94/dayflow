I updated the docs for F002 in five files. I wrote the rule from the `WindowGestureGuard` source files and the coordinator's summary. I did not open `F002/prompt.md` or `033-implementer-repair1-result.md`, and I changed no code or audit files.

- **`docs/V1_SPEC.md`:**
  - AC-TF63 now cites "follow-ups F001 and F002".
  - I removed the "Not covered" list. The text now says the main window guards the app content.
  - Each picker (week sheet, compact chooser sheet, date dialog) is its own window. Any second finger anywhere in it cancels the whole window gesture, with or without a swipe pending or active. It lists the strip beside the handle, the handle, content, insets, backdrop and the area around the date box.
  - It states the rest of the rule: the cue clears at once, both fingers are ignored until all lift, and the picker keeps its period and selection in either release order. One-finger behaviour is unchanged.
  - I added the consequence that in a picker window any multi-finger use is cancelled, whatever the first finger rests on. The existing main-window consequence stays.
- **`docs/DECISIONS.md`:**
  - **D-74:** the uncovered-areas sentence is replaced by the window hook (`InstallWindowGestureGuard`), the rule above and the note that it is the owner's F002 instruction.
  - **D-74 evidence cell:** it now reads "device verification: see the task audit ... follow-ups F001 and F002; no physical device and no spoken TalkBack". This replaces the earlier emulator claim.
  - **P-34 (35):** marked "Resolved by follow-up F002", citing `docs/tasks/2026-12-08-planner-shortcuts/follow-ups/F002/` (reproduction, red/green device tests). The number is kept and its wording is now past tense.
  - **P-34 (36):** added that in picker windows any multi-finger use is cancelled, whatever the first finger rests on (for example a resting finger and a tap on a week row). It stays pending owner review.
- **`docs/ARCHITECTURE.md`:**
  - The "scrims … not covered" sentence is replaced by `InstallWindowGestureGuard`: the `expect` in `commonMain`, and the Android `actual` that wraps the window found through `DialogWindowProvider`.
  - It covers restore on dispose, or pass-through if another wrapper sits on top. It states the event rule: cancel, a synthesised `ACTION_CANCEL`, swallow until the final up or cancel, with a new down resetting it.
  - It says the Compose guards remain for test injection and as a fallback, and that the main window has no hook.
- **`docs/DESIGN.md`:** the swipe row and device checklist item 10 now state the picker-window rule. The old "scrims not covered" check is replaced by checks on the strip beside the handle, the backdrop, and a resting finger with a tap on a week row.
- **`CLAUDE.md`:** the planner-shortcuts sentence adds "with a window-level guard in the pickers from follow-up F002".

**Left unchanged on purpose**
- **README:** it mentions only the D-74 clause and states no limitation.
- **`AGENTS.md`:** it has no gesture detail.
- **AC-TF46 and AC-TF62:** they concern the edge zone and are unaffected.
- **The Compose-guard KDoc claims in my earlier edits:** still accurate as the fallback.

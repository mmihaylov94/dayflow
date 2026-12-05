APPLY mode (same task). Your D010 draft was applied by the coordinator with device results filled in; see the current `git diff -- '*.md'` outside `docs/tasks`.

The reviewer's D017 docs findings are in `agents/017-reviewer-result.md`, and the dispositions are in `decisions.md` R3-1. The device evidence is `evidence/002-ui-review.md`, including the round-2 sections. Edit only these files: `docs/IMPLEMENTATION_PLAN.md`, `docs/DESIGN.md`, `README.md`, `docs/ARCHITECTURE.md`, `docs/DECISIONS.md`, `docs/V1_SPEC.md`.

1. **Finding 1, must-fix.** Replace the unconditional short-window claim in `IMPLEMENTATION_PLAN.md` (the "Remaining" known-limit sentence) and in the `DESIGN.md:5` known-limit sentence. Use the reviewer's wording or an equivalent that says:
   - on a phone in landscape with the keyboard open, the top bar scrolls with the form and the focused field's label scrolls out of view;
   - at default text size with a standard docked keyboard, the field and its error just fit above the pinned actions (checked on a Pixel 8 emulator);
   - at 200% text the error does not fit (confirmed on the emulator), and a taller keyboard may also prevent the fit.
2. **Finding 2.** No qualifier needed: split screen was re-checked in both panes on the final snapshot and stays pinned. Keep the existing claims, and make sure no sentence says split screen uses short mode.
3. **Finding 3.** `README.md` build record (around line 89): last verified 2026-12-05, full `./gradlew build` with 326 host tests. Keep the sentence's existing structure.
4. **Finding 4.** `ARCHITECTURE.md`:
   - add one line to the source tree (around lines 68-70) for the shared `app/dayflow/theme` package (`DayflowTheme`, Material colour scheme plus header roles via `LocalDayflowColors`, named text styles);
   - add one clause to the Android wiring note (around line 57) that `MainActivity` sets light status-bar icons for the plum header.
5. **Finding 5.** Add a P-16 row to `DECISIONS.md`, after P-15 or the last P- entry, in the same table format: the short-window editor (T-09, R1-D1, R2-1 in the task's decisions).
   - **Trigger:** less than 220 dp × font scale, minimum 220 dp, between the status bar and the keyboard or navigation bar.
   - **Behaviour:** the top bar scrolls with the form; the action row loses its vertical padding but keeps its 48 dp buttons; the focus scroll targets the field and its error, not the label.
   - **Reason:** this keeps the pinned Cancel and Save the owner asked for.
   - **Limit:** the 200% text case.
   - Phrase it like P-13, as a choice the owner may revisit.
6. **Finding 6.** In `V1_SPEC.md:9`, say that some device checks are still outstanding (see the task audit). The `IMPLEMENTATION_PLAN.md:3` step-3 status line may mention the D-31 redesign in a few words.

Make no claims beyond the evidence. Outstanding: a spoken TalkBack walkthrough, Retry on a device, right-to-left layout. Report the exact changed lines.

**Outcome: the code change contains only comments, and its comments are accurate. One docs sentence still claims more than was verified (finding 1). Everything else here is optional.**

## What I checked

- **Comments only:** I compared `product-r1.diff` with the D022 diff and with the current file (lines 103–112, 145–174, 269, 307, 460–463, 539). The code lines are the same seven D022 changes. The rest of the delta is the five comment edits listed in D028.
- **Comment accuracy:**
  - The `FieldTarget` KDoc now covers the case where the keyboard opens after the scroll (P-16).
  - The `LabeledField` KDoc now says callers attach the error requester.
  - The effect comments now say "both scrolls" and that the error scroll is skipped when the first one is cancelled.
  - All of this matches what the code does.
- **Manifest:** `008-content.json` has the same 130 entries as 007. The changed hashes include `TaskEditorScreen.kt`, `DECISIONS.md`, `DESIGN.md` and `IMPLEMENTATION_PLAN.md`. I spot-checked 12 other entries and they are unchanged: build scripts, the version catalog, `gradle.properties`, the view model, `PlannerUiState`, the CI workflow, AGENTS, README, V1_SPEC and ARCHITECTURE. I could not compare every entry or recompute hashes.
- **Keeping the device evidence:** there is no executable change, so the device results from 10e14afe still hold, as P2-11 says.
- **Docs applied:** the new text is in all three files, and no stale "error does not fit" text remains in README, ARCHITECTURE or V1_SPEC.
- **Evidence rows checked against the captures:**
  - Row 98: the cursor and text line are the lower ~16 dp, px 74–115.
  - Row 102: now labelled as inferred.
  - Row 103: dump shows field top px 68, viewport from 74, error 226–268, so 76 dp in 74 dp.
  - Row 104: error is 36 of its 42 px, with the letters intact.
- **D025 build on 10e14afe:** exit 0, 326 tests with 0 failures, fingerprint unchanged. I accept it for the old snapshot. Its compile tasks were up to date, which is fine because the source was unchanged.

## Findings

1. **Must-fix (docs, one phrase). P-16 claims portrait without saying which text size was checked.**
   - `docs/DECISIONS.md:52` says "In portrait the label, field and error are all visible", under the "Verified on a Pixel 8 emulator" lead-in.
   - Only default-size portrait was checked (row 105, 6E). No portrait validation with the keyboard open at 200% is recorded on this snapshot or an earlier one; row 31 only says the editor scrolls and the actions stay visible.
   - **Fix:** "At default text size in portrait, the label, field and error are all visible."

2. **Optional (docs precision). The "about 2 dp under the status bar" result only applies when Save is tapped with the keyboard already open.**
   - On the default-size keyboard-closed path (row 104), the whole field is visible and about 6 px of the error's line sits behind the row instead.
   - "Complete error visible" holds on both paths.
   - **Fix:** in `DECISIONS.md:52`, `DESIGN.md:5` and `IMPLEMENTATION_PLAN.md:56`, add "with the keyboard open", or write "up to about 2 dp".

3. **Optional (evidence). Row 101 gives the wrong reason.**
   - It says "the D023 wait does not run on this path, because no keyboard opens."
   - D023's own report (`agents/023-implementer-result.md:5`) says that with the keyboard closed it waited up to 500 ms for the keyboard, then continued. So D023 only delayed the same two scrolls.
   - The conclusion still holds as an inference, because the viewport does not change.
   - **Fix:** "the D023 wait only adds its 500 ms timeout before the same scrolls; equivalence with D024 is inferred, not re-run."

4. **Optional (evidence). Row 100 cites a dump that isn't in the folder.**
   - It says "a uiautomator dump showed …" after Keep editing, but there is no such dump in `.dayflow/p002-evidence/`. Only the dialog dump is there, and `tmp.xml` has no editor nodes.
   - **Fix:** if the dump was not kept, add "(dump not kept)".

## Gate status

I am **not approving yet.** Approval needs two things:

- **D029 passes on d5910288:** exit 0, 326 tests with 0 failures, lint passing, and the same fingerprint before and after. The Kotlin compile should actually rerun this time, because the source file changed.
- **Finding 1 is applied.**

If the finding 1 edit is exactly the phrase above and the manifest delta shows only `docs/DECISIONS.md`, I don't need another review pass. That change is prose-only, so it keeps both D029 and the device evidence valid. Findings 2–4 don't block approval.

**Remaining gaps:**
- I did not check whether the workflow tooling CI reads `DESIGN.md` or `DECISIONS.md`; CI on the pushed head covers that.
- I did not recompute hashes or compare all 130 manifest entries.
- Category and Notes are still checked in code only.
- TalkBack, right-to-left and a taller keyboard were not checked.

Files:
- c:\Users\mmiha\Programming\Dayflow\docs\DECISIONS.md
- c:\Users\mmiha\Programming\Dayflow\docs\DESIGN.md
- c:\Users\mmiha\Programming\Dayflow\docs\IMPLEMENTATION_PLAN.md
- c:\Users\mmiha\Programming\Dayflow\docs\tasks\2026-12-05-android-redesign\evidence\002-ui-review.md
- c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\TaskEditorScreen.kt
- c:\Users\mmiha\Programming\Dayflow\.dayflow\p002-evidence\product-r1.diff
- c:\Users\mmiha\Programming\Dayflow\.dayflow\p002-evidence\docs.diff

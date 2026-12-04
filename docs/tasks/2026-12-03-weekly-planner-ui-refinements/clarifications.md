# Clarifications

Questions are derived from plans/001-draft.md section 4. Asked in one batch via AskUserQuestion.
Routine spacing, colour and icon choices were not asked, per prompts/001.md.

## Batch 1 — asked 2026-12-03T15:22Z (see correction below) — status: ANSWERED 2026-12-03T15:11Z

Correction (coordinator, 2026-12-03T15:11Z): the "asked" time above and the "15:20Z" in the
plans/001-draft.md header were estimated, not read from a clock; the shell clock read 15:11Z when the
answers arrived, so both events happened at about 15:09–15:11Z. Later timestamps are read from the clock.

All answers below are the user's actual selections in the AskUserQuestion dialog (no free-text notes).

### C1 (plan Q1) — editor week "Change"
Question: In the compact task editor, what should the assigned-week "Change" action open?
Options:
1. Inline arrows (Recommended) — expands an inline section under the compact week row with previous/next
   week buttons, one week per tap as today. Smallest change; survives rotation; distant weeks take many taps.
2. Dialog with arrows — a dialog with previous/next and OK/Cancel; adds pending-week and revert logic.
3. Date picker — a Material date picker; any picked date assigns its Monday week. Faster for distant weeks,
   but more UI and date/timezone-conversion risk.
User answer: "Inline arrows (Recommended)" (option 1).

### C2 (plan Q2) — meaning of "reveal the task"
Question: After saving into the viewed week (or using the "Saved to…" Show action), the destination category
expands. What should "reveal the task" do?
Options:
1. Scroll only (Recommended) — scroll until the task row is fully visible and not under the floating button;
   no highlight; screen-reader focus is not moved.
2. Scroll + highlight — also briefly highlight the row; extra animation not covered by automated tests.
3. Scroll + a11y focus — also move screen-reader focus to the row; behaviour varies between Android versions.
User answer: "Scroll only (Recommended)" (option 1).

### C3 (plan Q3) — Compose UI-test dependency
Question: Should this task add Compose UI-test dependencies (ui-test under Robolectric host tests) to automate
focus/scroll/semantics checks?
Options:
1. No: state tests + emulator (Recommended) — no new dependencies; host tests cover state; focus, scrolling
   and semantics are verified by the emulator walkthrough only, stated in PR #3.
2. Yes, add UI tests — adds ui-test dependencies to androidHostTest; automates semantics/scroll assertions;
   setup risk with AGP 9 KMP host tests; no real keyboard simulation; more time.
User answer: "No: state + emulator (Recommended)" (option 1).

### C4 (plan Q4) — untouched categories when contents change
Question: For a category you have NOT manually expanded/collapsed in a week, what should happen when its task
count changes during the session?
Options:
1. Follow defaults live (Recommended) — untouched categories re-apply the rule: becoming populated expands,
   becoming empty collapses. Manual choices are only overridden by the required expand-on-save.
2. Freeze on first load — each category keeps the state computed when the week first loaded until toggled.
User answer: "Follow defaults live (Recommended)" (option 1).

### Exact dialog text as sent (verbatim; the entries above were drafted before sending and differ slightly)

1. header "Week change" — In the compact task editor, what should the assigned-week "Change" action open?
   - Inline arrows (Recommended): Expands an inline section under the compact week row with previous/next week buttons, one week per tap as today. Smallest change; survives rotation; distant weeks take many taps.
   - Dialog with arrows: A dialog with previous/next and OK/Cancel. Adds pending-week and revert logic.
   - Date picker: A Material date picker; any picked date assigns its Monday week. Faster for distant weeks, but more UI and date/timezone-conversion risk.
   - Selected: Inline arrows (Recommended)
2. header "Reveal" — After saving into the viewed week (or using the "Saved to…" Show action), the destination category expands. What should "reveal the task" do?
   - Scroll only (Recommended): Scroll until the task row is fully visible and not under the floating button. No highlight; screen-reader focus is not moved.
   - Scroll + highlight: Also briefly highlight the row. Extra animation code not covered by automated tests.
   - Scroll + a11y focus: Also move screen-reader focus to the row. Behaviour varies between Android versions.
   - Selected: Scroll only (Recommended)
3. header "UI tests" — Should this task add Compose UI-test dependencies (ui-test under Robolectric host tests) to automate focus/scroll/semantics checks for the planner UI?
   - No: state + emulator (Recommended): No new dependencies. Host tests cover state; focus, scrolling and semantics are verified by the emulator walkthrough only, stated in PR #3.
   - Yes, add UI tests: Adds ui-test dependencies to androidHostTest to automate semantics/scroll assertions. Setup risk with AGP 9 KMP host tests; no real keyboard simulation; more time.
   - Selected: No: state + emulator (Recommended)
4. header "Defaults" — For a category you have NOT manually expanded or collapsed in a week, what should happen when its task count changes during the session (first task added, or last task moved away)?
   - Follow defaults live (Recommended): Untouched categories re-apply the rule: becoming populated expands, becoming empty collapses. Manual choices are only overridden by the required expand-on-save.
   - Freeze on first load: Each category keeps the state computed when the week first loaded until you toggle it.
   - Selected: Follow defaults live (Recommended)
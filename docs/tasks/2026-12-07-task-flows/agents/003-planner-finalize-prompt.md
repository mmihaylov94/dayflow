# Planner resume (D003): finalize plan revision 002

Owner answers are in `questions/001.md`. Q1 (Profile name "Dayflow user"), Q2 (Room draft tables surviving kill and force-stop) and Q3 (remove spaces around the dash for same-month ranges only) confirm your defaults. **Q4 differs:** "Only today onward": when a Daily or Choose-days repeat is created (or restarted/re-enabled) in the current week, skip selected days already before today; created on Thursday for Mon/Wed/Fri, the first occurrence is Friday.

Return **plan revision 002** as a delta against revision 001 (`agents/002-planner-result.md`), not a full rewrite: list only the sections, ACs and rules that change, with exact replacement text. Cover at least:
- The anchor rule for new, added, restarted and re-enabled Daily/WEEKDAYS (and undated Once per week, if affected) series under Q4: assigned week in the future vs current vs past weeks (state what happens when the assigned week is entirely before today), the case where no selected day remains in the current week (does the series start next week, and which week does the edited row move to?), and how the edited row's own date is chosen. Keep AC-TF28 (Mon/Wed/Fri in the week of 7 Dec 2026 gives three rows) true by fixing the test clock to Monday 7 Dec 2026, and add an AC for the Thursday case.
- Whether Q4 also changes split/"This and following" behaviour (it should not move a split occurrence earlier than today unnecessarily, but must still preserve Monday and Wednesday).
- Q1–Q3 recorded as decided (no longer open), with the P-34 note updated.
Keep it short. Do not reread files you already read unless a change needs a fresh citation.

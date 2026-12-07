# F001 review dispositions (coordinator)

Source: [W-review D035 result](../agents/035-code-reviewer-f001-result.md) on snapshot 62112c5. All four owner
findings are judged resolved. These review findings are a new set raised by this round's review. Their repair round
here is the first for this set; the FU1/FU2 rounds counted in context.md are not reset.

| # | Finding | Disposition |
| --- | --- | --- |
| R1 (major) | Schema v7 was changed in place (`editor_draft.checklist_pending`, identity hash cb7f832b… → 91c3c18e…); a device that ran the published PR head 0496a0d crashes on launch | **Accept; fix.** Restore 0496a0d's v7 schema and add version 8 with an AutoMigration 7→8 that adds the column (default 0). Verify 6→8 and 7→8 in host migration tests, and 0496a0d → new build on a device. Owner: W-impl-C. |
| R2 (minor) | On create, add-repeat and restart, a dated reminder picked in the save still moves k weeks with its deadline | **Keep, pending the owner (P-34 item 27).** It is consistent with decision 003 / Q4 and the approved Saturday test; editor and storage agree, so it is never a silent storage refusal. Reported to the owner. |
| R3 (minor) | Changing only the reminder's time on a split counts as explicit and keeps the old date (Fri 11 10:00 while the row moves to Tue 15) | **Accept; refine the rule.** The date is explicit only when the reminder's date changed; the time is always taken as entered. A time-only change therefore moves the date with the row (inherited date) at the new time. The same applies in `splitReminder` and `startReminder`, and so in the editor, the repository and the fake. Owner: W-impl-A. |
| R4 (nit) | TaskDateFormat KDoc claims bg-BG "09:00 ч." | **Accept.** Owner: W-impl-B. |
| R5 (nit) | Option pill rows rely on in-pill wrapping; a single long word could break mid-word on narrower screens | **Accept.** Use the same measured fallback as the weekday rows (stack options when a label's longest word does not fit). Owner: W-impl-B. |
| R6 (docs) | D-67/D-68, DATA_MODEL reminder-template row and P-34 need the final rule | **Accept.** W-docs after the repairs. |

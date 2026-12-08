The G1 rule is documented in `docs/DECISIONS.md` and `docs/V1_SPEC.md`. I changed nothing else and did not commit. I ran no checks, and I did not open the F002 evidence file, which isn't in the F002 evidence folder yet. The AC-TF44 sentence about the Dec 18 device check therefore rests on your brief, not on a recorded result.

**`docs/DECISIONS.md`, D-67**
- I appended this to the end of the "Reminders (F001)" sentence, after "refused outside the window of D-68.":

> On a "This and following" split the window is measured only from the deadline the row has after the split (moved k weeks), or from S when undated, never from the draft's unmoved deadline: a dated Fri 11 Dec Daily occurrence changed to Tue/Thu moves to Tue 15 Dec with deadline Fri 18 Dec, so Fri 18 and Thu 24 Dec 09:00 save and Fri 11 and Fri 25 Dec are refused with nothing written (the due-date message when dated, the "day it is scheduled" message when undated; `splitsRecurringSeries` in `Reminder.kt` lets the editor, repository and fake agree; follow-up F002).

- D-48, D-68 and P-34 do not say a split's reminder is measured from the entered due date, so I left them alone.

**`docs/V1_SPEC.md`**
- **Row at line 127 ("Recurring tasks (U-5)"):** after "and by the repository before any write" I inserted "; for a "This and following" split the window is instead measured from the deadline the row has after the split (AC-TF44)". The next sentence, "A deadline-only split…", follows it.
- **Task flows heading:** "AC-TF1 to AC-TF44" (was TF43).
- **Status line:** now "follow-up F002 adds AC-TF44 (the split reminder window);", placed after "adds AC-TF39 to AC-TF43;".
- **Release boundary paragraph:** "AC-TF1 to AC-TF44".
- **New row AC-TF44 (H, M for the Dec 18 case), after AC-TF43:**
  - It states the rule and the Fri 11 Dec Daily example moving to Tue 15 Dec with deadline Fri 18 Dec.
  - Fri 18 Dec 09:00 and Thu 24 Dec 09:00 save as entered. Fri 11 Dec 09:00 and Fri 25 Dec 09:00 are refused with nothing written.
  - The editor shows the due-date message when the draft has a deadline and the "day it is scheduled" message when it is undated. It also opens More and focuses Reminder.
  - The repository and the fake refuse with `IllegalArgumentException` before any write.
  - Create, add repeat, restart, "This occurrence" and inherited reminders are stated as unchanged.
  - Closing sentence: "The Dec 18 case was checked on a Pixel_8 emulator (task audit `follow-ups/F002/evidence/002-device-verification.md`); the refusals are host-tested."

**`docs/DATA_MODEL.md`:** not changed. Its splits bullet already says the reminder is measured "from the moved deadline, or from S when undated".

**Not done**
- Per report 044, the KDocs in `task/Task.kt` (lines 148–150) and `data/TaskOperations.kt` (line 43) still describe the old order of checks. They are outside my files.
- Report 044 also says the full host run had one failure, `TaskReminderRepositoryTest.aReminderSurvivesReopeningTheDatabase`. It passed when its class was rerun alone, and the cause was not established.

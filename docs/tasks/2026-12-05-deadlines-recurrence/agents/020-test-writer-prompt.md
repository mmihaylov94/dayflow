Assignment: D020, dayflow-test-writer, W-test, resume, repair round 2 regressions (the LAST allowed round) — WRITE ONLY, run nothing yet
Goal and done condition: Add host regressions for decisions.md R-7, R-8, R-9 using the exact scenarios in agents/018-reviewer-result.md:
- N1(a): weekly anchored Sat 5 Dec; move 19 Dec to Fri 4 Dec with "This and following"; then rename N's 25 Dec with "This and following" → 1 Jan and 8 Jan still exist exactly once; further prepare adds the next dates, no duplicates.
- N1(b): daily; move 10 Dec to 8 Dec "This and following" → old 9 Dec row is recurring (chainContinues) and offers scope; stop at old 8 Dec ends N too; rename at old 8 Dec leaves one row per date from 8 Dec; each followed by a further prepare.
- N2: weekly; rename 2 Jan "This and following", stop at 12 Dec, rename 5 Dec "This and following" → after a further prepare nothing after 12 Dec except completed rows.
- N3: complete 2 Jan early, stop at 19 Dec, set Weekly again on 19 Dec → after prepare 2 Jan has exactly one row, still completed.
- start_date: a split piece's start_date = D (even when its anchor is earlier); a created series' start_date = its anchor.
Settled contract: `task_series.start_date TEXT NOT NULL`; `SeriesRow` in RecurrenceTestSupport gains `startDate` and the raw SELECT reads `start_date`; TaskOperations unchanged. Put the new tests in TaskSeriesChainTest (keep names ≤ ~81 chars for the Windows path limit). R-10 (list scroll) is a screen behaviour verified on the emulator; add a host/commonTest only if there is an existing seam, otherwise say so.
State: implementer D019 is changing product files in parallel; do not run Gradle until resumed for the integrated run.
Ownership: commonTest/**, androidHostTest/**, androidDeviceTest/**.
Return: files and tests added; assumptions about the implementation to reconcile at the join.

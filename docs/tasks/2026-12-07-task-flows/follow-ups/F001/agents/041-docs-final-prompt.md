F001 documentation final pass for W-docs (resumed, APPLY mode). Your D036 edits are uncommitted in
C:/Users/mmiha/Programming/dayflow-task-flows (now at 45cd28f). Read follow-ups/F001/decisions/001-review-dispositions.md
and the results agents/037-, 038- and 039-*-result.md. Edit documentation only; do not commit.

Changed facts since D036:
1. Schema: the column `editor_draft.checklist_pending` is now in **schema v8** (AutoMigration 7→8, default 0). v7 is
   unchanged as published at 0496a0d (hash cb7f832b266f6dc6d5ce32689c7187e6); v8 hash 91c3c18ef7812ce81128d6f24ad0c9dc.
   Fix D-66, P-35 (or wherever you put it), DATA_MODEL (schema version, table row and hash lines) and ARCHITECTURE,
   and every place that now says "schema v7" for the current version (README, AGENTS, CLAUDE, V1_SPEC, DESIGN,
   ROADMAP). Keep the v7 history as v7.
2. Reminder rule (R3): the time is always as entered. The date is explicit only when it differs from the stored
   reminder's date; then it is kept as entered. Otherwise (unchanged, or only the time changed) the date moves with
   the row: undated split D→S, dated k weeks with the deadline, undated start k weeks, dated start always with the
   deadline. Update D-67, D-68 if it describes the template rule, the DATA_MODEL reminder-template row, and AC-TF30/42.
3. The review's docs note: D-67 still says the edited row moves "with its deadline and reminder"; make it exact.
4. Option pills (R5): the option rows stack into fewer equal columns when a word would not fit; words never break.
   Update D-65 and AC-TF41.
5. Device verification exists now (follow-ups/F001/evidence/002-device-verification.md). FU1, FU2 (restore and
   Discard), FU3 en-US/en-GB/bg-BG and FU4 (light, dark, 360 dp / 200 %) were checked on Pixel_8 API 36. The full device
   suite passed except an environment-gated class, which the coordinator re-runs. Replace "not yet run" or
   "host-tested only" for these items with that, keeping API 26/32 as not run for F001.
6. Stale ranges you listed: README line 5, AGENTS line 11, CLAUDE line 5 and ROADMAP lines 8 and 16 (D-59 to D-68 →
   D-69, P-34 item counts, AC-TF range, schema v8). Do not edit the task audit folder.
Report each file and section changed.

# Clarifications

Asked by the coordinator via AskUserQuestion after draft plan 001 (questions derived from its section 4).
Asked and answered: 2026-12-05T18:28Z (answer recorded 2026-12-05T18:28:21Z). Status: all answered.

## Q1 — Catch-up (answered)

Question: "Recurring tasks after a long absence: when you reopen Dayflow after days away, how far back should it create the occurrences you missed? (Occurrences already stored before you left are always kept.)"

Options:
- Last 7 days (Recommended): At most 7 missed daily or 1 missed weekly occurrence is created. Older missed dates are skipped and never appear in the later unfinished-task review.
- Last 14 days: A longer Overdue list after a holiday, but more missed history is available for review.
- Only the most recent one: Creates just the latest missed occurrence per series. Smallest backlog, least history.

User answer: **Last 7 days (Recommended)**

## Q2 — Split scope (answered)

Question: "When you edit a recurring task with \"This and following\", what should happen to later occurrences that you already changed individually (for example, one you moved to another week)?"

Options:
- Replace them (Recommended): Calendar-app behavior: later unfinished occurrences are regenerated from the edit and individual tweaks are lost. Completed occurrences are always kept.
- Keep individual changes: Tweaked occurrences survive the edit. Needs per-occurrence override tracking, which makes the implementation and testing more complex.

User answer: **Replace them (Recommended)**

## Q3 — Editor order (answered)

Question: "Where should the new Due date and Repeat fields go in the compact task editor?"

Options:
- After Week (Recommended): Title, Category, Notes, Week, Due date, Repeat, then the delete button at the end. D-30's "delete directly below Week" changes to "at the end of the form".
- After Category: Title, Category, Due date, Repeat, Notes, Week, delete. Puts scheduling higher but changes the order recorded in V1_SPEC.

User answer: **After Week (Recommended)**

## Q4 — Roadmap (answered)

Question: "How should the roadmap be relabelled? The proposal names this milestone \"v1.1: Trial readiness\" (this task plus Inbox, unfinished-task review, completion history and one reminder per task as follow-ups) and moves recurrence and reminders out of v3. What happens to the rest of v2?"

Options:
- Remove only Today (Recommended): v2 keeps optional day assignment (for later review) and backup/restore.
- Also drop day assignment: v2 shrinks to backup/restore only.

User answer: **Remove only Today (Recommended)**

## Q5 — Residual recurrence defect after the repair limit (answered, asked 2026-12-05T20:26Z)

Question: "Both allowed repair rounds are used. The reviewer still has one must-fix (N4): after a repeating task's due date is moved earlier with \"This and following\", a later \"This and following\" edit on an occurrence between the old and new dates can create duplicate occurrences (in one path indefinitely). The fix is two one-line changes plus two regression tests, then the full check run and one more targeted re-review. How should I proceed?"

Options:
- Authorize a third repair round (Recommended): fix N4 (and the small R-10 re-entry timing gap) with tests, rerun checks and re-review, then deliver.
- Deliver as is: open the draft PR with N4 recorded as a known defect for a follow-up task.
- Stop here: leave the branch uncommitted at the checkpoint for you to decide later.

User answer: **Third repair round (Recommended)** (2026-12-05T20:28Z)

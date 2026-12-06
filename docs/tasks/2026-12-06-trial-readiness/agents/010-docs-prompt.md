Assignment: D010, dayflow-docs-updater, logical worker W-docs, new, phase docs (DRAFT mode, read-only).

Goal and done condition: a precise proposed documentation patch, which you return in your report and do not apply, describing what this milestone actually built. Device evidence is still pending, so mark any claim that depends on it (cold launch, icon masks, reminder delivery on a device) with "[device: pending]". Do not claim device acceptance. The coordinator applies the patch, or asks you to apply it, after the device route and review repairs.

Read: AGENTS.md; README.md; CLAUDE.md; docs/ROADMAP.md, PRODUCT_SPEC.md, V1_SPEC.md, DATA_MODEL.md, DECISIONS.md, DESIGN.md, ARCHITECTURE.md, IMPLEMENTATION_PLAN.md (whichever exist); plan 003 (docs/tasks/2026-12-06-trial-readiness/agents/001-planner-result.md + delta 003-planner-result.md, delta wins); decisions.md and clarifications.md in that task folder; and the implementation and test results agents/004..008-*-result.md. Verify claims against the code under apps/mobile. Where a result and the code disagree, the code wins; report the disagreement.

Cover:
- **ROADMAP:** the four features plus the icon and splash as shipped in milestone v1.1 / D-32 trial readiness; what remains (TalkBack spoken walkthrough deferred; remote deletion of the two merged branches pending).
- **PRODUCT_SPEC / V1_SPEC:**
  - Inbox, including how a due Inbox task appears in the inline overview.
  - Review and rescheduling, with the recurrence rules (C-7).
  - Completion history (U-6: from the current completedAt; what reopen and complete-again do).
  - Reminders: one per task, local wall time, series-relative within −6..+6 days (U-5), permission handling, exact vs inexact (U-7/U-9: may be up to an hour late), the missed-delivery rule (24 h; Boot/Time/Zone only, C-14), C-5 as built (A's updatedAt rule and its side effect), DST behaviour, the daily wake, the 50 cap, offline.
  - Notification tap (C-6). The new acceptance criteria AC-34..AC-56.
- **DATA_MODEL:**
  - Schema v3 (nullable week_start, reminder_at, the series reminder_offset_days/reminder_time, the indexes) and the non-destructive AutoMigration.
  - The D-14 relaxation for Inbox only.
  - Background generation to today+14 (P-18 update), C-2/C-8.
- **DECISIONS:** new entries for the owner choices U-5..U-9 and the agent decisions that change product behaviour (S-05 shortcut row, C-1..C-14 as applicable, A's C-5 rule, forget entries kept), in the existing format and numbering.
- **DESIGN:** the shortcut row, the Inbox, Review and History screens, the week chooser, the reminder row and notices, the bell, the launcher icon and splash (#553249, the emblem above centre with "Dayflow" beneath; adaptive plus themed).
- **ARCHITECTURE:** the reminder runtime (reconciler, store, receivers, ReminderHost, MainActivity/App boundary), core-splashscreen.
- **README / AGENTS.md / CLAUDE.md:** short status lines (CLAUDE.md currently describes v1.1 as compact header, deadlines and recurrence; update it to the trial-readiness milestone as shipped).

Ownership: READ ONLY in this assignment; no edits. Checks: none.

Return: the outcome; then, per file, the exact proposed text (unified-diff style or "replace section X with …"), kept concise and in the repo's existing tone; then the code-versus-result disagreements you found, and a list of the claims marked "[device: pending]".

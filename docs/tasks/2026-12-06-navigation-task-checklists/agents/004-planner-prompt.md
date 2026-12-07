Assignment: D004, dayflow-planner, W-planner, resume, plan (critique corrections)

Goal and done condition: Produce revision 003 as a delta against plans/002-final.md (which amends 001-draft): header, then full replacement text only for the sections you change, "unchanged" for the rest. Done when every accepted disposition in reviews/001-plan.md is reflected (findings 1–13, 14a–c, and the reminders-on-moves gap), with acceptance criteria and tests updated to match, and nothing else changes.

State: branch feat/2026-12-06-navigation-task-checklists, base 5292be1, snapshot WRITING (no code yet).

Delta since your last assignment: an independent critic reviewed 002 (agents/003-critic-result.md). Dispositions in reviews/001-plan.md — read both. Key corrections:
- J1 additive only; removals/type changes in a coordinated J1b where Implementer A may make mechanical compile fixes in other owners' files (state this in ownership).
- One shared internal complete/reopen helper used by TaskRepository and ListRepository.setItemChecked (U-1 everywhere); fake state sharing defined.
- Series checklist template source at create-with-repeat, add-repeat, restart, split (before generate()); changesSeries includes mode and checklist structure.
- Compose UI device test for disabled bar slot / Categories / Profile settings and Review enabled at zero.
- moveTask removed or ruled; createTask atomic with ABORT item inserts; orphan sweep after bulk deletes; edit-save never writes checked state for existing IDs; I5/I3/split edge cases defined; queries read task_checklist_items for progress; C-2 doc wording; AC-100 same-day note; import "already on list" wins; ListKind.fromId maps shopping; source ids have the named reader; drop Inbox badge and Review count.
- Define reminder_at behaviour when a move or conflict resolution changes due_date, consistent with the reminder window rule in TaskRepository (read `requireTemplateInWindow` / `Details.draftTemplate` around TaskRepository.kt:363), and test a later edit/repeat of such a row.

Binding decisions unchanged: U-1..U-4, C-1, C-2, P-33 defaults.
Read: reviews/001-plan.md; agents/003-critic-result.md; the code lines it cites where you need confirmation.
Ownership: READ ONLY. Checks: NO COMMANDS. Dependencies: you are the only active worker.
Return: outcome; revision 003 delta (I will save it as plans/003-final.md); remaining gaps.

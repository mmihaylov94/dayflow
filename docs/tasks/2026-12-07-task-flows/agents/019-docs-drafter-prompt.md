# Documentation drafter brief (D019): DRAFT mode, read-only

Task `docs/tasks/2026-12-07-task-flows`. Worktree `C:/Users/mmiha/Programming/dayflow-task-flows`, branch `feat/2026-12-07-task-flows`, frozen at commit c8db9f3. You are in **DRAFT mode**: do not edit any file. Return exact proposed patches (unified diff, or exact old/new text blocks per file) that I will apply after review.

## Inputs
- **What was delivered:** the implementer reports `agents/007-…`, `011-…`, `013-…`, `010-…` and `016-implementer-c-result.md`, plus the coordinator decisions in `decisions/001-…`, `002-…` and `003-…`.
- **Device walk:** `evidence/002-device-walk-1.md`.
- **Plan documentation sections:**
  - `agents/002-planner-result.md` section 8;
  - `agents/003-planner-result.md` section 5;
  - `agents/005-planner-result.md` section H, with D-59 to D-68, P-34 and the DESIGN.md Q4 note text.
- **Owner answers:** `questions/001.md`.
- **Request:** `prompts/001.md`. Its last paragraph says: "Update affected specifications, decisions and project guidance so future work starts from the HTML prototype. Keep DESIGN.md linked to it."

## Files to cover
Propose a change for each, or say why none is needed:
- **`docs/DESIGN.md`:**
  - Keep the owner's "Current design reference" text unchanged.
  - Add the Q4 owner-decision note quoted in revision 003 section H.
  - Add a short implementation-status line pointing to this task's audit.
  - Mark the superseded baseline rows.
  - The owner modified this file; do not rewrite their prose.
- **`docs/V1_SPEC.md`:** new or amended acceptance criteria, and the superseded ACs marked, per section 8.
- **`docs/DECISIONS.md`:** D-59 to D-68 and P-34, continuing the existing format after D-58 and P-33. Include:
  - the owner decisions Q1–Q4;
  - the A1 dispositions, especially the split week shift;
  - the B2 deviations listed in `016-implementer-c-result.md`, as P-34 items pending owner review.
- **`docs/DATA_MODEL.md`:** schema v7 (`task_series.weekdays`, `due_offset_days`, `editor_draft*`), the series-start rule and undated reminders.
- **`docs/ARCHITECTURE.md`:** `WeekRangeFormat` (interface plus Android actual, provided via `App`), `EditorDraftStore` / `RoomEditorDraftStore`, and the ON_STOP flush hook.
- **`README.md`, `AGENTS.md`, `CLAUDE.md`:**
  - Scope lines: bottom bar Inbox/Weekly/Profile, Profile page, task details, inline subtasks, recoverable drafts, Choose days and undated repeats, schema v7.
  - The design source is the HTML prototype.
  - Keep AGENTS.md and CLAUDE.md consistent with each other.
  - Do not claim device checks that are not recorded: spoken TalkBack stays deferred, and API 26/32 and en-GB device checks are still pending.
- **`docs/IMPLEMENTATION_PLAN.md` and `docs/ROADMAP.md`:** only if they list items this change supersedes.

## Rules
- Describe only behaviour that the reports and code show as delivered.
- Mark anything pending as pending.
- Keep the project's concise style.
- Read the current files to match their structure and numbering.

## Return
- The patches.
- A list of files you decided need no change, with reasons.
- Any inconsistencies you found between docs and code.

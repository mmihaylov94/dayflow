# Planner brief (D001, W-planner, new)

Task: docs/tasks/2026-12-08-planner-shortcuts (feature, branch feat/2026-12-08-planner-shortcuts).
Exact request: [prompts/001.md](../prompts/001.md). Read it first; it is authoritative.

## Changed facts already settled by the coordinator

- The approved design is committed on the task branch as `docs/task-flow-prototype.html`
  (commit aa575f3, blob 298b7e98). The tracked prototype was unchanged upstream since d36d052, so no
  reconciliation was needed. The design delta is exactly `git diff d36d052 aa575f3 -- docs/task-flow-prototype.html`
  (~380 lines). Read that diff rather than the whole prototype; consult the full file only for context.
- Key prototype behaviour in that diff (verify against it, do not rely on this summary):
  - One drag is assigned once from its starting surface; a row drag is never promoted to a week change.
    Slop 9 px, horizontal only when |dx| >= 1.5|dy|; edge-start within 18 px of the screen side is ignored
    (system back gesture). Week change on the header/planner open space/category headings at |dx| >= 64 px;
    task rows keep their existing 40%-width completion/delete thresholds. A drag that has passed slop
    suppresses the following click (so a cancelled header drag does not open the picker).
  - Tapping the active Weekly tab when viewing another week returns to the current week (accessible label
    "Weekly, return to current week"); switching weeks announces the range.
  - Pickers: month-grid week picker (browse/editor) and date calendar swipe by month at >= 64 px by
    invoking the visible enabled arrow, so swipes inherit the allowed date range (deadline bounds). Compact
    move/link pickers swipe one week. Nothing applies until the confirm button. The planner behind a picker
    must never move.
  - Task details: each subtask row is a swipe track; a right drag >= 72 px toggles via the same checkItem
    logic as tapping (with a "Check"/"Reopen" clue revealed while dragging). Announcement adds
    ". Task completed"/". Task reopened" when the parent changes.
  - Editor: each populated subtask row gets a trash icon button ("Remove subtask <title or n>");
    removal pushes {row, index} on a stack kept in the draft cache; a "Subtask removed" bar with Undo
    restores the latest removal at its original index with the same ID and checked state. The trailing
    empty "Add subtask" field has no trash button. Enter/Next moves to the next row's input.
  - The prototype also shortens the task-delete confirmation copy ("Are you sure you want to delete?",
    no body). This is NOT in the user's numbered list; check what Android shows today and raise it as a
    question if it differs, rather than silently including or excluding it.

## What to produce

A bounded, testable plan in your normal structure: goal, exclusions, acceptance criteria (one per
user-visible requirement, including short / vertical / cancelled drags, task-row swipes unchanged, picker
bounds incl. weeks spanning two months or years, Save / Undo / Discard and draft recovery), a code map with
exact files/functions, ownership split for at most one implementer plus one test writer with disjoint files
and settled interfaces (state/ViewModel API names and signatures the tests will call), and checks.

Constraints to respect (read the cited sections, not whole documents):
- AGENTS.md (scope, architecture: shared code free of android.*/dalvik.*; Android-only APIs reviewed).
- docs/DESIGN.md "Current design reference" and gesture/accessibility sections relevant to this change.
- docs/DECISIONS.md: whether these shortcuts need new D-numbers (D-69 is the latest in scope); propose
  entries, do not write them.
- Existing code: `apps/mobile/composeApp/src/commonMain/kotlin/app/dayflow/planner/` (WeeklyPlannerScreen.kt,
  WeeklyPlannerViewModel.kt, TaskEditorScreen.kt, ChecklistEditorSection.kt, PlannerUiState.kt, App.kt) and
  the editor draft store (`EditorDraftStore`, D-66). Find the existing task-row swipe, week picker, date
  picker, compact move/link pickers, task details, and how deadline bounds are enforced in pickers.
- Determine whether draft-recovery of removed subtasks needs a draft-format change (EditorDraftStore
  serialization) and whether any Room schema change is needed (expected: none). Say so explicitly.
- Verification: host tests for ViewModel/state logic; Android device (emulator) acceptance through normal
  entry points per `.claude/skills/dayflow-ui-review/SKILL.md`; existing androidDeviceTest acceptance tests
  are available if gestures are better scripted there. Name which checks the coordinator should run.

Ask only material questions (put them in a "Questions" section with options and your recommended default).
Do not implement. Return the plan as your final message.

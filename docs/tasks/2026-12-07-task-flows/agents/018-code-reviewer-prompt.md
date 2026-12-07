# Code review brief (D018): task-flows, full diff

You are the independent code reviewer for task `docs/tasks/2026-12-07-task-flows`. You are read-only. Repository worktree: `C:/Users/mmiha/Programming/dayflow-task-flows`, branch `feat/2026-12-07-task-flows`, frozen at commit c8db9f3. The freeze manifest is `evidence/003-freeze-manifest.json`.

**Review the complete change against `origin/main`:** about 155 files under `apps/mobile`. Use `git diff origin/main...HEAD` through your read tools; if you cannot run git, read the files named in the reports below.

## What it must do
- **Request:** `prompts/001.md`.
- **Owner answers:** `questions/001.md`.
- **Plan:** revision 001 `agents/002-planner-result.md`, then the deltas `agents/003-planner-result.md` and `agents/005-planner-result.md`. Later revisions win; acceptance criteria AC-TF1 to AC-TF37 are in section 3 plus section E.
- **Coordinator decisions:** `decisions/001-critique-dispositions.md`, `002-f0-contract-freeze.md`, `003-a1-deviation-dispositions.md`.
- **Design target:** `docs/task-flow-prototype.html` with `docs/DESIGN.md` "Current design reference".
- **Project rules:** `AGENTS.md`. In particular:
  - commonMain contains no `android.*`;
  - Room sits behind the repository;
  - stable string IDs, never ordinals;
  - migrations are non-destructive;
  - offline only.

## Reports from the writers (claims to verify, not facts)
- Slice 0: `agents/007-implementer-a-result.md`
- A1: `agents/011-implementer-a-result.md` and `013-implementer-a-fix-result.md`
- B1: `agents/010-implementer-b-result.md`
- B2: `agents/016-implementer-c-result.md`
- Tests: `agents/012-…`, `015-…` and `017-test-writer-b2-result.md`

## Actual check results so far
These are writer-reported; I verify them in one check run after repairs.
- **Host tests:** `android-host-tests` passed with 1600 tests and 0 failures on c8db9f3 (test writer, D017).
- **Shared check and device-test build:** `android-shared-check` and device-test compilation passed.
- **Full build and debug app:** `android-build` and `android-assemble-debug` passed on the B2 snapshot (7d89c44).
- **Device suite** (emulator API 36): 972 tests, with 2 failing by design. They expose defect D1 below, and the other two failures were environment-only.

## Already known (do not re-report; you may add evidence or severity)
- **D1 (device test):** a refused Save expands More but does not move focus to non-text controls (Week button, weekday chips, probably Due date and Reminder). See `TaskEditorScreen.kt` around lines 210–241.
- **F1 (my device walk, `evidence/002-device-walk-1.md`):** at 360 dp and 200% font the header range wraps inside the year instead of at the dash.
- **F2 (device walk):** subtask rows are full outlined text fields, not the prototype's compact inline rows.

## Focus areas
- **Data safety:**
  - the 6→7 migration and the spec;
  - series generation, `seriesStart` and splits, which must never lose or duplicate occurrences or relink history;
  - draft store races, and the resurrection or double-create paths (`newTaskId`, `draftJob`, `flushDraft`, restore fallbacks).
- **Completion semantics:** details ticks; manual complete and reopen with flagged items; removing rows never completes; reminder cancel and List linkage.
- **The ViewModel:** state consistency across navigation, details, editor and picker; the return path and viewed week; the reminder-tap routing gated by `draftReady`.
- **Regressions in preserved behaviour** (request flow 9): due overview, Overdue, week-bounded deadlines, conflicts, Inbox scheduling, import, History.
- **Accessibility semantics:** picker rows, chips, disabled Profile rows, the header button.
- **Overengineering or dead code** introduced by this change. Examples: `startEditing` kept for tests, `showCurrentWeek`, unused strings.

## Return
Prioritised findings: blocker, major, minor, nit. Each finding gives:
- the file and line;
- concrete evidence, such as a code excerpt or a failing scenario;
- the requirement it breaks (AC or rule);
- a suggested fix direction.

Separate confirmed defects from risks you could not confirm. Say explicitly which focus areas you checked and found sound. Do not edit files.

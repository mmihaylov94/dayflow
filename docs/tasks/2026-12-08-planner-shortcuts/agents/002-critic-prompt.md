# Plan critic brief (D002, W-critic, new)

Task: docs/tasks/2026-12-08-planner-shortcuts (feature). Repository root c:\Users\mmiha\Programming\Dayflow,
branch feat/2026-12-08-planner-shortcuts.

Critique once, independently:
- Request: [prompts/001.md](../prompts/001.md) (authoritative).
- Plan: [agents/001-planner-result.md](001-planner-result.md), finalized by [plan/001-final.md](../plan/001-final.md)
  with the user's answers in [questions/001.md](../questions/001.md) (custom Dayflow date calendar; delete dialog unchanged).
- Approved design delta: `git diff d36d052 aa575f3 -- docs/task-flow-prototype.html` (you have no shell; read the
  committed `docs/task-flow-prototype.html` gesture code near lines 857-945, subtask functions near 373-397,
  calendar functions near 613-650).

Check against the actual code under `apps/mobile/composeApp/src/commonMain/kotlin/app/dayflow/`:
requirement gaps versus the request, wrong assumptions about existing code (e.g. Compose pointer-event ordering for
the parent `periodSwipe` vs `SwipeActionRow`/`LazyColumn`/clickable children, tap suppression after slop, bottom-sheet
drag interplay, edge zone), data risks (schema v9 migration, draft recovery, checklist re-emission, Save/Discard
semantics, recurring scope), overengineering, missing verification, and ownership/interface problems that would
block a parallel implementer and test writer.

Return prioritized findings (blocker / major / minor), each with evidence (file:line) and a concrete correction.
Do not rewrite the plan or implement. Keep it concise.

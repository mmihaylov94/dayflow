# Plan critic brief (D004)

Task `docs/tasks/2026-12-07-task-flows`, worktree `C:/Users/mmiha/Programming/dayflow-task-flows` (app in `apps/mobile`). Read-only.

Critique the finalized plan once, independently: revision 001 `agents/002-planner-result.md` plus the delta `agents/003-planner-result.md` (index `plan/002.md`). Check it against the exact request (`prompts/001.md`), the owner's answers (`questions/001.md`), the design target (`docs/DESIGN.md` "Current design reference" and `docs/task-flow-prototype.html`; coordinator's walk `evidence/001-prototype-walk.md` with screenshots under `evidence/prototype/`) and the actual code. Verify the plan's file:line claims and its listed assumptions where they matter; do not repeat the whole investigation.

Report prioritized, actionable findings (blocker / major / minor) with evidence (file:line or request quote), each with the concrete correction. Look especially for:
- requirements in the request that the plan misses or contradicts (all nine flows plus acceptance and delivery);
- data-loss or duplication risks in schema v7, the migration, the series-start rule (Q4), splits and the editor draft (including how a restored draft interacts with a task edited or deleted elsewhere, and with recurrence scope dialogs);
- overengineering or unnecessary scope (for example the English fallback formatter, the draft table design, anything not required);
- contradictions with the shipped baseline behaviour that the request says to preserve;
- gaps in verification (host vs device vs manual) and in the work split (ownership collisions, interface order, too-large slices for one implementer);
- whether the assumptions listed at the end of revision 001 hold (reminder taps opening details, Robolectric ICU support for `DateIntervalFormat`, Clear refused for occurrences, "Saved to" with Show).
Keep the report focused; no rewrite of the plan.

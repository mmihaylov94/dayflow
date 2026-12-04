Assignment: D005, dayflow-planner, W-planner, resume, phase plan correction
Goal: produce plan revision 003 as a corrections addendum to your D002 final plan. Do not restate the whole plan. List each changed section with its replacement text, so that D002 plus this addendum is the complete binding plan.
State: unchanged (HEAD 9680bec, product tree clean).
Delta: the critic's findings are in agents/004-critic-result.md; read them. The coordinator's dispositions (decisions.md K5) accept the following:
- F1: in the Room host test, advance `clock` between the two creates.
- F2: map the plan's C1–C5 onto the P-15 C1–C8 entries explicitly, and include C8.
- F3: if the fallback icon is used, also update the PlannerIcons.kt header and P-12.
- F4: emulator steps record the starting counts and check +1/−1, or use an empty category or week.
- F5: add a commonTest that swipes while `holdEmissions` is active and expects the shown-state direction, one storage call and no message. The Risk 1 decision stays out of scope.
- F7: add a note to A6/AC-09 that a re-offered Retry while an editor is open does nothing (pre-existing behavior).
- F8: in the task-gone test, assert `deleteCalls == 2`.
F6 needs no change. Keep ownership and the interfaces unchanged.
Ownership: READ ONLY. Checks: NO COMMANDS.
Return: the addendum, plus an explicit statement that ownership and the interfaces are unchanged (or what changed).

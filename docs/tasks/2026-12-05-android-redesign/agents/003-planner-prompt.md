Assignment: D003, dayflow-planner, W-planner, resume, plan correction after critique

Goal and done condition: Produce plan revision 002 that incorporates the accepted critique dispositions. Return it as a concise delta against your 001 plan (changed/added criteria, steps, tests, verification rows and gaps), complete enough that an implementer can work from 001 + this delta. Do not re-investigate unchanged areas.

State: branch feat/2026-12-05-android-redesign, base 90fa682, no product edits.

Decisions: T-01 user: keep the notes indicator (secondary 14/20 under title). T-03: snackbar clearance in scope. Accepted critique: docs/tasks/2026-12-05-android-redesign/agents/002-critic-result.md findings 1–10, dispositions in decisions.md (CR-1..CR-10). In short:
- CR-1 measured SnackbarHost height added to LazyColumn bottom padding and revealItem clearance; nav-bar inset as Modifier padding; device check; remove from known limits.
- CR-2 editor form and bottom row centered, max 640 dp; top bar background full width; week header control row also capped at 640 dp.
- CR-3 map inverseSurface/inverseOnSurface/inversePrimary, errorContainer/onErrorContainer, surfaceVariant explicitly, with contrast tests (propose concrete values derived from the palette).
- CR-4 Retry device check recorded as outstanding acceptance; no fault-injection hook.
- CR-5 header-colored backdrop so panel corners show; loading/failure bodies on the panel.
- CR-6 divider is a sibling below SwipeActionRow in the same lazy item.
- CR-7 no TextFieldState migration; fallback = unmet DESIGN item; category field gets the same label position.
- CR-8 reordered AC-17 steps, inset screenshots, one 3-button navigation pass.
- CR-9 serialize: implementer first, then test writer writes DayflowThemeTest and PlannerTextTest independently from DESIGN.md.
- CR-10 no new animations.
- Toolbar Back and bottom Cancel disabled while save/delete runs, system Back unchanged (existing behavior).

Ownership: READ ONLY. Checks: NO COMMANDS.

Return: outcome; plan 002 delta; any remaining questions; gaps.

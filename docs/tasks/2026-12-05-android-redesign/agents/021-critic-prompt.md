Assignment: D021, dayflow-plan-critic, W-critic, replacement (prior runtime ad93bdb40dee7f2bc belongs to the previous session), phase critique (prompt 002).
Goal and done condition: Independently critique plan 003 (agents/020-planner-result.md) against prompts/002.md and the actual code. Report prioritized, actionable findings: requirement gaps, overengineering, regressions in other editor states, and missing verification. Budget: at most 12 read/search calls; reserve turns for the report. Report unverified claims as gaps.
State: branch feat/2026-12-05-android-redesign at 3fb5061, clean tree.
Decisions: Cancel and Save stay pinned (T-09, the owner's request). Short mode, R1-D1 (in short mode the field area excludes the label) and R2-1 (threshold scaled by fontScale) stay. There is no Compose UI-test dependency, deliberately.
Read: prompts/002.md; agents/020-planner-result.md; apps/mobile/composeApp/src/commonMain/kotlin/app/dayflow/planner/TaskEditorScreen.kt (FieldTarget, the focus LaunchedEffect around 140-161, LabeledField, supportingText of Title, Category and Notes); evidence/002-ui-review.md rows 6A and 6H.
Facts: in 6H (Pixel 8, 420 dpi, 200%, landscape, keyboard docked) the form viewport is px 74 to about 254 (about 69 dp). The red field fills it and its bottom border is cut off, so the field alone is taller than the viewport. The coordinator is reproducing on the current build in parallel.
Ownership: READ ONLY. Checks: NO COMMANDS.
Return: outcome, numbered findings (severity, evidence, suggested change), gaps, next action.

Assignment: D040, dayflow-implementer, W-impl2, resume, REPAIR round 1 (prompt 002): V-2
Goal and done condition: Fix review 006 finding 2 (agents/038-reviewer-result.md) as decided in decisions.md "Prompt 002: review 006 dispositions" V-2.
- After "Show fewer", if the toggle is not fully visible, scroll to the "Due today" heading when the heading, the three preview rows and the toggle fit in the viewport. Otherwise scroll to the toggle, as now.
- Keep the stable key and the existing revealItem behaviour for other callers.
Ownership: commonMain/.../planner/WeeklyPlannerScreen.kt only. Implementer D039 is editing data/** at the same time, and the test writer owns tests.
Checks: focused only, from apps/mobile: `./gradlew :composeApp:checkSharedSources :composeApp:compileAndroidMain --console=plain`. Planner tests run in the verification wave.
Return: files changed, behaviour, focused command and exit code.

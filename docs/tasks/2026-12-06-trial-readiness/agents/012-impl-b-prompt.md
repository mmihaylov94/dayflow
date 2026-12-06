Assignment: D012, dayflow-implementer, logical worker W-impl-B, resume (runtime af6a78f9fb95c3351), phase repair (round 1 of at most 2).

Goal and done condition: fix review-001 findings R1-8 and R1-9 as dispositioned in docs/tasks/2026-12-06-trial-readiness/decisions.md ("Code review 001 dispositions"); the review is agents/009-review-result.md, findings 8 and 9. Each fix has a regression test. `./gradlew :composeApp:checkSharedSources :composeApp:testAndroidHostTest` passes from apps/mobile.

- **R1-8:** "Moved N tasks to {range}" counts only rows whose week actually changed. `MoveTasksResult.moved` includes tasks already in the target week, so compare against the week they had before the move. If nothing changed, show no "Moved" message. Close the chooser and keep the selection behaviour you think is consistent, and report what you chose. Test in `commonTest/.../planner/WeeklyPlannerReviewTest.kt`, covering a mix of changed and unchanged rows, plus one unchanged-only case.
- **R1-9:** the reminder bell uses the ViewModel's injected clock rather than reading `Clock.System`/the system zone during composition (`ListScreen.kt:87-88`, `InboxScreen.kt:91`, and anywhere else it does). Expose `now` (or a precomputed flag) through state. Test in `commonTest/.../planner/PlannerRowsShortcutsTest.kt` or the relevant VM test, with a fixed clock.

Ownership (write): `planner/*`, `App.kt`, and the two test files named above (additions only). Not yours: `task/*`, `data/*`, androidMain `reminder/*`, androidApp, other tests, `docs/`. Implementer A works in parallel on those files.

Checks: Gradle is shared with implementer A. Run scoped first (`--tests 'app.dayflow.planner.*'`), then the full command once. Report exact commands, exit codes and test counts. Keep it short: about 15 tool calls.

Return (≈150 words): changes, tests, checks, choices made.

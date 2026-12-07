Assignment: D016, dayflow-test-writer, W-tests, resume, implement (integrate tests; you are the single check runner)

Goal and done condition: Make every test source set compile against the now-integrated code and run the host tests once. Done when `:composeApp:compileAndroidHostTest` and `:composeApp:compileAndroidDeviceTest` succeed, and one `:composeApp:testAndroidHostTest` run has completed with every failure classified as (a) test bug you fixed, (b) fixture that violates the week-bounded rule (fix with a valid pair, an Inbox task or `insertLegacyRow`), or (c) suspected product defect (do NOT change the assertion; report it with the owner: Implementer A for data/task/lists models, Implementer B for planner/lists-ui).

State: all writers have finished and are idle; you are the only active worker. Main code compiles (agents/013-implementer-b-result.md). Snapshot stable apart from your test edits.

Delta since your last assignment:
- Implementer B part 1 renames (agents/011-implementer-b-result.md): `selectTab`, `navigateBack`, `openProfileMenu`/`dismissProfileMenu`, `RowDateStyle`/`dateStyle()`, `relativeWeek`, `describeWeekHeader` order, `ListsMessage.Imported(...)`; removed shortcuts, `PlannerText.shortcutText` etc. Delete `PlannerRowsShortcutsTest.kt`; update `PlannerTextTest`, `PlannerIconsTest`, `WeekHeaderLabelsTest`, `PlannerRowsDueTest`, `ListsViewModelTest`, `HeaderSemanticsAcceptanceTest`, `WeeklyPlanner*Test`, `WorkedExampleIntegrationTest` callers.
- Implementer B part 2 shape changes (agents/013-implementer-b-result.md): `setDueToday`/`setDueTomorrow` do nothing outside the task's week; Save is blocked until a stored checklist has loaded; `PlannerMessage.MoveFailed` gained `deadlines`; new conflict state in `WeekChooserState`.
- Implementer A (agents/014-implementer-a-result.md): TaskCompletionWriter, series sources, generation copy, orphan sweep, linked items via writer; a tick doesn't change `tasks.updated_at`.
- Your fixture-audit gap list (agents/015-test-writer-result.md) applies now.
New view-model/UI/device tests are the next assignment; do not write them now beyond what compiling requires.

Ownership: test source sets only. Checks (you hold the only slot), from apps/mobile: the two compile tasks, then `./gradlew :composeApp:testAndroidHostTest --continue` once at the end (reruns of individual failing classes while fixing are fine). Record the exact final command, totals and failures.

Return: outcome; files changed/deleted; final command and totals; failures by class (a)/(b)/(c) with test names and evidence for (c); next action. Stop and report by ~45 turns even if incomplete.

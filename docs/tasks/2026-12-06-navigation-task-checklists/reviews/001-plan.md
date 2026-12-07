# Plan critique dispositions

Critique: [agents/003-critic-result.md](../agents/003-critic-result.md) (D003, independent dayflow-plan-critic, 12-call budget used) on [plans/002-final.md](../plans/002-final.md). Dispositions by the coordinator, 2026-12-06. Accepted findings go to the same planner for revision 003.

| # | Severity | Disposition | Reason / correction |
| --- | --- | --- | --- |
| 1 | Blocker | Accept | composeApp is one module; J1 must compile. Correction: J1 is additive only (new types/methods with defaults; old members kept, deprecated where needed). All removals and type changes (sealed `MoveTasksResult`, `ListKind.SHOPPING`, trip ops/models, `ItemsImported` fields) land in a coordinated J1b where Implementer A may make mechanical compile fixes in other owners' files, recorded in ownership. |
| 2 | Major | Accept | `ListRepository.setItemChecked` bypasses TaskRepository. One shared internal complete/reopen helper (ticks+flags on complete, unticks flagged on reopen) used by TaskRepository and ListRepository inside their transactions; add to step 2.6; U-1 cases in `ListLinkedTaskTest`; define fake state sharing. |
| 3 | Major | Accept | Name the source of `series_checklist_items`/`content_mode` at each of the four series-creation points (create with repeat, add repeat, restart, split), written before `generate()`; extend `changesSeries` with mode and checklist structure; add split-after-due-change test. |
| 4 | Major | Accept | Add a Compose UI (device) test asserting the right bar slot, Categories and Profile settings are not enabled and do nothing on click, and Review is enabled with zero unfinished tasks. |
| 5 | Minor | Accept | Delete `TaskRepository.moveTask` if unused, otherwise route through the rule; list it in step 2.2. |
| 6 | Minor | Accept | `createTask` writes task, checklist items and series items in one transaction; item inserts ABORT on conflict. |
| 7 | Minor | Accept | After each bulk task delete, delete orphaned `task_checklist_items` in the same transaction (`task_id NOT IN tasks`). |
| 8 | Minor | Accept | Edit-save checklist diff never writes `checked_at`/`checked_by_completion` for existing IDs; test tick → rename → Save keeps the tick. |
| 9 | Minor | Accept | Define and test: I5 (adding items on a completed task reopens via the shared reopen helper, unticking flagged items); draft-removal leaving all ticked does not auto-complete on Save (I3, only a tick auto-completes) and the editor shows that the task can be completed; split deleting future unfinished occurrences discards their ticks (stated, consistent with existing regeneration). |
| 10 | Minor | Accept | Week/Inbox/Review/overview queries read `task_checklist_items` so a non-completing tick re-emits progress; host test. |
| 11 | Minor | Accept | DATA_MODEL and V1_SPEC say plainly a pre-update trip cannot be resumed or converted in the app (U-4, C-2), its rows are kept, and what a later forward change would do. |
| 12 | Minor | Accept | AC-100 states that a moved earlier occurrence can share a day with the next occurrence of the same series; not a duplicate. |
| 13 | Minor | Accept | "Already on the list" wins over "repeated in selection" for titles present on the list; add to AC-103. |
| 14a | Optional | Accept | `ListKind.fromId` maps a leftover `shopping` to CHECKLIST. |
| 14b | Optional | Accept (name a reader) | Keep `source_list_id`/`source_item_id`: the editor of an existing checklist task uses them to show the source template and offer its not-yet-attached items. |
| 14c | Optional | Accept (trim) | Drop the Inbox tab badge and the Review count in the menu (unrequested). |
| Gap: reminders on moves | — | Accept as plan item | Planner must define what happens to `reminder_at` when a move/conflict resolution changes `due_date` (e.g. shift the reminder by the same day offset, or clear with notice), consistent with the reminder window rule, and add a test for a later edit/repeat of such a row. |
| Other gaps | — | Noted | `occurrenceRow` week, split anchor for grandfathered rows, `moveTask` callers, fake state sharing, Show guard code, `onPostMigrate` transaction: implementer confirms; covered by tests in revision 003. |

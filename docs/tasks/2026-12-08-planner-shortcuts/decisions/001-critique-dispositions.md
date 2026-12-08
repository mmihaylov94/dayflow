# Critique dispositions (coordinator, after D003)

Source: [agents/003-critic-result.md](../agents/003-critic-result.md). All findings are accepted; the corrections are
material (gesture mechanism, interfaces, a missing calendar sub-plan), so the same planner is resumed to revise the plan.

| # | Severity | Disposition | Reason |
| --- | --- | --- | --- |
| 1 | Blocker | Accept | Overview rows, plus/show-due/Overdue controls, the due-failure row and disabled (pending) `SwipeActionRow` do not consume horizontal drags; an explicit opt-out (`blocksPeriodSwipe`) and a disabled-row block are needed. `SwipeActionRow.kt` may change only to keep blocking while disabled; its thresholds/actions stay unchanged. |
| 2 | Major | Accept | `clickable` consumes the down; use `awaitFirstDown(requireUnconsumed = false)` and treat only consumed position changes as a child claim. |
| 3 | Major | Accept | Matches the prototype's release-time angle check; add `dy` to `periodSwipeStep` and `subtaskSwipeToggles`. |
| 4 | Major | Accept | Edge zone in window coordinates (18 dp from the window's left/right edges, or the system-gesture insets if larger), never the surface's own edges. |
| 5 | Major | Accept | Header consumes the slop-crossing move in either direction so a vertical drag does not fire the range tap; panel only claims horizontal drags. |
| 6 | Major | Accept | Calendar sub-plan required: state location, `browsableMonths` helper, confirm labels, both call sites, Monday-first/locale digits. Prefer the prototype labels ("Use date" for due/conflict, "Next" for the reminder date) only if that does not change other flows; the planner decides with evidence. |
| 7 | Major | Accept | Guard `removeSubtask` on `isChecklistLoaded`; `currentDraft()` writes empty removals with `checklistPending`; host test. |
| 8 | Major | Accept | Agree test tags in the interface. |
| m1 | Minor | Accept | One-shot focus request in state. |
| m2 | Minor | Accept | AutoMigration 8 to 9; `8.json` unchanged; existing draft-store/migration tests updated by the test writer. |
| m3 | Minor | Accept | State the stored-row dependency in AC-TF59. |
| m4 | Minor | Accept | Trailing-row Next keeps today's behaviour; state it. |
| m5 | Minor | Accept | Derived getter. |
| m6 | Minor | Accept | Add the listed device checks. |

The critic did not read `TaskDetailScreen.kt`, `WeekPickerDialog.kt`, `WeekChooserSheet.kt` or `App.kt` (turn limit); the
planner's revision should confirm those code-map entries.

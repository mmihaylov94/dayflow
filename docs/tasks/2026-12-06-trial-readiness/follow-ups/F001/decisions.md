# F001 decisions

| ID | Time | Decision | Reason |
| --- | --- | --- | --- |
| S-F1-0 | 2026-12-06 | **(agent)** The round runs on the parent's recorder (dispatch, result, checkpoint, delivery). Its start and finish are checkpoints naming F001; the outcome report is linked from the delivery evidence. | The repository recorder has no follow-up or outcome events, and the Kordrun runtime refuses this task (context.md). |
| S-F1-1 | 2026-12-06 | **(agent)** F1-1 is fixed with a nullable `reopened_at` column (schema v4, `AutoMigration(3,4)`), replacing the `updatedAt <= reminder time` rule. Edits and moves no longer suppress a late delivery; a reopen after the reminder time still does. This supersedes the R1-4 disposition ("document the side effect"). A targeted critique is required because it adds a migration. | Owner direction in prompt F001; the stored data cannot otherwise tell a reopen from an edit. |
| S-F1-2 | 2026-12-06 | **(agent)** The plan critic is not re-run in full and the planner is not resumed: the plan is a coordinator plan for two bounded findings (FOLLOW_UP.md). Only the migration choice gets the targeted critique. | Bounded follow-up. |

## Targeted critique dispositions (D018, [result](agents/018-critic-result.md)): verdict keep S-F1-1

| ID | Finding | Disposition | Action |
| --- | --- | --- | --- |
| CF-1 | major: the F1-2 cancel must not use the `delivered` value read at the start of the check | **Accept** | Run the cancel after missed reminders are posted, using the fresh read (`:115`), before pruning. Regression: a delivering-reason check posts A's missed reminder while cancelling B's stale notification; A stays showing. |
| CF-2 | major: "a copy or split starts null" is wrong and invites a reset | **Accept** | Plan 002: set `reopened_at` only in `markIncomplete`; every UPDATE keeps it; only newly inserted rows start null. Repository tests: reopen sets it; complete, edit, move, a "This and following" split and adoption keep it. |
| CF-3 | major: `aNewerDatabaseVersionIsNotWiped` stamps 4 | **Accept** | Stamp current version + 1 (5); mechanical update by implementer A. |
| CF-4 | minor: emulator v3 identity | **Accept** | Before the device step, compare each emulator's `room_master_table.identity_hash` with `3.json`; upgrade over the existing install as a free v3→v4 device check. |
| CF-5 | coverage confirmed: one reopen statement | **Noted** | Single assignment inside `markIncomplete`'s UPDATE. |
| CF-6 | minor: churn | **Accept** | `Task.reopenedAt: Instant? = null` default. |
| S-F1-3 | 2026-12-06 | **(agent)** `ReminderRescheduleReceiverTest.anEditOrMoveAfterTheReminderTimeMeansItWasSeenAndNothingIsDeliveredLate` asserts the C-5 side effect the owner rejected. It is rewritten by W-test (the test owner) to assert one late delivery per edited or moved task on the Boot/TimeChanged route, and a reopened-after-the-time case on the same route is added so that suppression stays covered there. This is a behaviour change by owner direction, not a weakened assertion. | Escalated by W-impl-A (D019), who did not own the file. |

## Independent review dispositions (D022, [result](agents/022-review-result.md)): F1-1 fixed, F1-2 fixed, gate approve (pending the full host run)

| ID | Finding | Disposition | Reason |
| --- | --- | --- | --- |
| RF-1 | low: process death between post and mark lets the next check remove a shown notification | **Defer (limitation)** | Needs the process to die between two consecutive calls; the reminder then still reaches the user on a Boot or time change within a day. Swapping the order changes delivery semantics late in the round; recorded under limitations. |
| RF-2 | low: `FakeTaskOperations.reopenTask` does not set `reopenedAt` | **Defer** | No planner test reads the field; parity can follow with the next change to the fake. |
| RF-3 | info: reopens before the upgrade are not recorded | **Accept as is** | v3 never stored them; documented in `TaskMigrationV4Test`. |
| RF-4 | info: reopen suppression on TimeChanged not separately tested | **Accept as is** | Same `isDeliverable` path as the tested Boot case. |

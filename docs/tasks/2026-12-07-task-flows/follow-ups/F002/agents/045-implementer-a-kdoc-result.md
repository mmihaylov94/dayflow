I updated both KDocs to match the G1 rule. Only comment text changed (3 lines replaced by 6 in each file), with no code or import changes. Nothing is committed and Gradle was not run.

**1. `C:/Users/mmiha/Programming/dayflow-task-flows/apps/mobile/composeApp/src/commonMain/kotlin/app/dayflow/task/Task.kt`** (`TaskDraft` preconditions, lines 148–153):
```
 * - when the save takes the series reminder template from the draft ([takesReminderTemplateFromDraft]), [reminderAt]
 *   is within the template window of its base ([reminderTemplateFor]). For a create, an added repeat or a restart the
 *   base is the deadline ([draftReminderFitsTemplate]) or, for an undated repeat, the edited row's occurrence date. For
 *   a "This and following" split ([splitsRecurringSeries]) only the placed reminder ([splitReminder]) is measured, from
 *   [SplitPlacement.reminderBase]: the deadline moved k weeks or, undated, the row's new occurrence date, never the
 *   draft's unmoved deadline (F002 G1).
```

**2. `C:/Users/mmiha/Programming/dayflow-task-flows/apps/mobile/composeApp/src/commonMain/kotlin/app/dayflow/data/TaskOperations.kt`** (preconditions list, lines 42–47):
```
 *   - a save that takes the series reminder template from the draft ([takesReminderTemplateFromDraft]) with a reminder
 *     outside the ±6-day template window. A create, an added repeat or a restart measures it from the draft's deadline
 *     ([draftReminderFitsTemplate]) or, for an undated repeat, from the edited row's occurrence date. A "This and
 *     following" split ([app.dayflow.task.splitsRecurringSeries]) measures only the placed reminder
 *     ([app.dayflow.task.splitReminder]) from [app.dayflow.task.SplitPlacement.reminderBase], the deadline moved k weeks
 *     or, undated, the row's new occurrence date, never from the draft's unmoved deadline (F002 G1).
```

In `TaskOperations.kt` the new references use full package names because the file doesn't import those symbols, and adding imports would have been a code change.

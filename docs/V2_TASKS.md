# Dayflow v2 · Claude task prompts

Run one block at a time with the user-level Kordrun plugin. The workflow starts from origin/main. Land the [specification](V2_SPEC.md) and this plan there before prompt 1, then review and merge each PR before starting the next. Use /kordrun:follow-up for corrections to an existing task. Each prompt authorizes only its numbered v2 slice beyond the v1.1 baseline.

## 1. Scheduling and ordering · #1, #2, #5, #6, #9, #17

The date model, sorting and repeat generator need the same migration and editor tests.

```text
/kordrun:task Implement Dayflow v2 section 1 of docs/V2_SPEC.md only. This explicitly extends the v1.1 scope in AGENTS.md. Replace Due date with Planned day and optional time, rename Inbox to Backlog, add High/Medium/Low priority and date-first ordering, hide invalid week shortcuts and add inclusive date or occurrence-count limits to all repeat modes. Use the section defaults unless contradicted by confirmed decisions. Update docs/task-flow-prototype.html first. Preserve existing dates, drafts, series, exceptions and reminders. Verify the section acceptance cases, Room upgrades, host tests, build and Android UI per repository guidance. Update affected docs and schema exports. Report evidence and gaps. Open one PR to main and do not merge.
```

## 2. Task actions and subtasks · #10, #11, #13, #14, #15

The overview must use the same row actions and completion decision as the rest of the planner.

```text
/kordrun:task Implement Dayflow v2 section 2 of docs/V2_SPEC.md only as an explicit extension of AGENTS.md. Design in docs/task-flow-prototype.html first. Add long-press menus, cloning, deletion, atomic subtask conversion, accessible drag reordering and a fully collapsible overview with standard row actions. Ask whether to complete open subtasks on every manual completion path. Both answers complete the task. Preserve that choice through editing and restart. Use the section defaults, reconcile D-53 and affected acceptance tests, and verify gesture conflicts, drafts, linked Lists, recurring tasks, History and reminders. Run section acceptance, host tests, build, migration checks if needed and Android UI verification. Update affected docs and schema exports. Report evidence and gaps. Open one PR to main and do not merge.
```

## 3. Categories and finding tasks · #4, #7, #12, #16

Search and persisted visibility both need stable category identities and the new ordering.

```text
/kordrun:task Implement Dayflow v2 section 3 of docs/V2_SPEC.md only. This explicitly authorizes managed categories in place of the fixed-category restriction in AGENTS.md. Design in docs/task-flow-prototype.html first. Enable Profile category management, migrate existing IDs safely, add offline task search and combined filters across weeks and Backlog, and persist Show completed and collapsed categories. Follow the section defaults and acceptance cases. Verify reassignment, series, drafts, History, list scheduling, restart and search results after edits. Run host tests, Room upgrade tests, build and Android UI verification. Update affected docs and schema exports. Report evidence and gaps. Open one PR to main and do not merge.
```

## 4. Measurable goals · #8

Reuse search for linking tasks and the established completion rules for progress.

```text
/kordrun:task Implement Dayflow v2 section 4 of docs/V2_SPEC.md only as an explicit extension of AGENTS.md. Design the Goals screen, progress and task linking in docs/task-flow-prototype.html first. Follow the section defaults for manual targets and completed-task targets. Reuse task search. Preserve task identity and history. Verify progress through completion, reopen, unlink, deletion and restart, including recurring occurrences and open subtasks. Run section acceptance, host tests, Room upgrades, build and Android UI verification. Update affected docs and schema exports. Report evidence and gaps. Open one PR to main and do not merge.
```

## 5. Backup and restore · #3

The first supported export should capture every v2 data type and preference.

```text
/kordrun:task Implement Dayflow v2 section 5 of docs/V2_SPEC.md only as an explicit extension of AGENTS.md. Design Profile backup, preview, confirmation and error states in docs/task-flow-prototype.html first. Implement offline versioned export and validated atomic replacement per section defaults, covering every persisted v2 feature and reminder reconciliation. Use disposable fixtures or an emulator for destructive restore tests. Verify round trips, cancellation, corrupt and unsupported files, rollback, restart and alarm behavior. Run section acceptance, host tests, build, applicable migration checks and Android UI verification. Document the format, limitations and user recovery steps. Update affected docs and schema exports. Report evidence and gaps. Open one PR to main and do not merge.
```

# F002 plan

Requested delta ([prompt](prompt.md)): measure the six-day reminder window of a "This and following" split from the
deadline the occurrence has after the split, in the editor and in the repository. Keep the explicitly picked reminder
date and time. Republish PR #23. Ordinary feedback, so no planner or critic. No scope change: F001's explicit and
inherited rule (D-67, `splitReminder`) and the undated rules stay as they are. Root cause: [context.md](context.md).

## G1 rule

When a save splits a recurring series ("This and following", draft with a repeat, reminder changed in this save):
- The draft-deadline check (`draftReminderFitsTemplate`) does not apply. The only window check is the existing
  placement check: `splitPlacement` then `splitReminder`, with the result within ±6 days of
  `SplitPlacement.reminderBase` (the deadline moved k weeks or, undated, the new slot S).
- The editor (`WeeklyPlannerViewModel.startSave` / `reminderFitsStorageBase`), the repository
  (`requireTemplateInWindow` / `split`) and `FakeTaskOperations` apply the same rule. Every other path (create, add
  repeat, restart, This occurrence) keeps `draftReminderFitsTemplate` unchanged.
- An editor refusal on a dated split shows `ReminderError.OUTSIDE_WINDOW` ("…within 6 days of the due date"); an
  undated one keeps `OUTSIDE_OCCURRENCE_WINDOW`.
- A refusal writes nothing: no row, series or reminder change.

## Acceptance (test clock Wed 9 Dec 2026)

The scenario: an existing Daily occurrence on Fri 11 Dec, due Fri 11 Dec, is changed to Weekly → Choose days Tue/Thu,
"This and following". The row moves to Tue 15 Dec (week of 14 Dec) and its deadline to Fri 18 Dec.

| Explicit reminder | Expected |
| --- | --- |
| none (control) | saves, as today |
| Fri 18 Dec 09:00 | saves; row Tue 15 Dec, deadline Fri 18 Dec, reminder Fri 18 Dec 09:00; still so after reload |
| Thu 24 Dec 09:00 (+6 days) | saves at the boundary |
| Fri 11 Dec 09:00 (−7 days) | refused; the editor shows the due-date window error; nothing written |
| Fri 25 Dec 09:00 (+7 days) | refused the same way |

Coverage:
1. **Editor through the real repository:** `WeeklyPlannerRepositoryIntegrationTest` (ViewModel with a Room
   repository). Save, reload persistence and the refusals, with series and rows unchanged.
2. **Real repository directly:** `TaskSplitReminderTest`. The same table: an accepted edit persists across a reopened
   repository, and a refusal throws the precondition with every row and the series unchanged.
3. **Editor with the fake:** `WeeklyPlannerEditorMoreTest`. The refusals show the right error with More open and
   Reminder focused.
4. The existing F001 split, inherited and undated tests stay green.

The new tests must fail on 93600e8 for the Dec 18 and Dec 24 cases before the fix.

## Work and ownership

| Step | Worker | Owns |
| --- | --- | --- |
| 1. Failing regressions | W-test (resume) | the three test files above; test fixtures |
| 2. Fix | implementer A (resume; wrote FU1/R3) | `WeeklyPlannerViewModel.kt`, `TaskRepository.kt`, `task/Reminder.kt` (only if a shared helper is cleaner), `FakeTaskOperations.kt` |
| 3. Independent review | W-review (resume) | read-only |
| 4. Docs | W-docs (resume) | DECISIONS (D-67 or P-34 wording), V1_SPEC/DATA_MODEL only if they state the old base |
| 5. Device check, configured checks, delivery | coordinator | follow-up audit |

Checks: the configured rules (shared-kotlin, storage, shared-ui, prose, plus android-build) on the final content, an
emulator walk of the Dec 18 case (saved occurrence, deadline and reminder recorded with screenshots), then CI on
the pushed head.

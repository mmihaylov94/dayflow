Follow-up F001 on PR #22, same task. Round brief: docs/tasks/2026-12-06-navigation-task-checklists/follow-ups/F001/plan.md ("F1-1" is the spec). Decisions S-F1-1 and S-F1-2: follow-ups/F001/decisions.md. RED evidence: follow-ups/F001/agents/030-test-writer-result.md, which names the tests and the failing assertions.

Changed facts: the owner found that a title-only "This and following" edit loses a series' notes. The cause is in `TaskRepository.split` (lines 654–672 at `0751d75`):
- `contentChanged` compares the draft with the stored row;
- when it is false, the new piece copies the old series' `content_mode` and template items;
- but `newSeries` always writes `notes = details.notes`.

Assignment (fix), only in `apps/mobile/composeApp/src/commonMain/kotlin/app/dayflow/data/TaskRepository.kt`:
1. In a split, content is one unit: mode, notes and template items.
   - *Changed in this save* means that, compared with the stored row, the draft has a different mode, different notes (notes mode; a checklist-mode draft has null notes, as `Details` does now) or a different checklist structure.
   - When changed, the new piece takes the draft's mode, notes and items (as `insertSeriesItems` does now).
   - Otherwise it takes the old series' mode, notes and items together (`copySeriesItems`, plus the old series' `notes`).
   - The edited row keeps the draft's own content (`moveToSeries` and `saveChecklist`, unchanged).
   - Title, category, anchor, the reminder template (`pieceTemplate`) and the generation rules are unchanged.
   - Keep `changesSeries` behaviour: it already counts notes. If you fold notes into `contentChanged`, check that `changesSeries` still returns the same values for every input.
2. `createTask`, adding a repeat, `restart` and stopping stay on the draft.
3. Update the KDoc: split step 3, the class header's "Series template"/content paragraph (around lines 86–110) and `newSeries` if its parameters change. Keep it concise.
4. Run the RED tests named in 030 plus `TaskChecklistRecurrenceTest`, `RecurrenceReviewRegressionTest` and the other `*Recurrence*`/`*Split*` repository tests in `androidHostTest/.../data/`, focused with `--tests` from `apps/mobile`. Do not run the full build; the test writer runs it on frozen content.

Ownership: `TaskRepository.kt` only. Do not edit the RED tests or weaken them. If a pre-existing test now fails because it asserted the old notes-from-draft behaviour (S-F1-2), do not change it. Report its name, assertion and why, and the coordinator routes it.

Report: the diff summary, the exact command and result line, every test that failed and why, and any behaviour you changed beyond S-F1-1/S-F1-2.

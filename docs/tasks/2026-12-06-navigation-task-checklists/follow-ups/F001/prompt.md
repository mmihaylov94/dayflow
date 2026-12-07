/kordrun:follow-up docs/tasks/2026-12-06-navigation-task-checklists

Fix the recurring-task notes loss on PR #22. Use the existing branch and PR.

Add a failing repository regression: create a weekly Notes task with “Bring receipts.” Switch one occurrence to Checklist using “This occurrence.” Reopen that occurrence, change only its title, and save with “This and following.” The edited occurrence must keep its checklist. Later occurrences must receive the new title and retain the series’ original notes.

Fix how the series split chooses the content mode, notes and checklist items so they stay consistent. Cover the reverse case too: a Checklist series with a one-off Notes occurrence must keep its template items after a title-only series edit. Verify that an intentional content change applied to “This and following” still propagates.

Record the failing and passing regressions in the follow-up audit and get an independent review. Return PR #22 to draft before publishing, then mark it ready when all three required CI checks pass on the new head. Leave it unmerged.

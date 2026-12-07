F001 repair, review D033 finding 4 (accepted; agents/033-code-reviewer-result.md). Comment only.

In `TaskRepository.kt`, the `editTask` KDoc (around lines 300–303) lists the series-wide fields as "title, category, notes, due date, reminder and repeat". Add the content mode and checklist structure, which `changesSeries` also counts. Change no executable code and no other file.

Do not run Gradle; W-tests is running a focused test class at the same time. Report the exact old and new comment text.

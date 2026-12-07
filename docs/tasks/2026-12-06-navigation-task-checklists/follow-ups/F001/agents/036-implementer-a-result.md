I updated the `editTask` KDoc so its list of series-wide fields now includes the content mode and checklist structure, which `changesSeries` also counts. This was a comment-only change, lines 303–305 of `C:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\data\TaskRepository.kt`. No executable code or other file changed.

Old:
```
     *   unfinished occurrences; with a repeat it splits the series (see [split]). When nothing series-wide changed
     *   (title, category, notes, due date, reminder and repeat), it only updates this row, so a week-only change saves
     *   and no change returns [TaskUnchanged].
```

New:
```
     *   unfinished occurrences; with a repeat it splits the series (see [split]). When nothing series-wide changed
     *   (title, category, notes, content mode, checklist structure, due date, reminder and repeat), it only updates this
     *   row, so a week-only change saves and no change returns [TaskUnchanged].
```

Checks: NOT RUN, as you instructed (no Gradle while W-tests is running).

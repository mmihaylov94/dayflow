# Handoff notes

Differences between a saved prompt file and the text actually sent, recorded instead of editing hashed evidence.

- D003 (agents/003-critic-prompt.md): the message sent to the critic ended with one extra line after the saved text: "(All task paths are relative to docs/tasks/2026-12-06-navigation-task-checklists/ in the repository c:\Users\mmiha\Programming\Dayflow.)" No other difference.
- D005 (agents/005-implementer-a-prompt.md): the message sent ended with one extra line: "(Repository root: c:\Users\mmiha\Programming\Dayflow. Task paths are relative to docs/tasks/2026-12-06-navigation-task-checklists/.)" No other difference.
- D008 (agents/008-implementer-b-prompt.md): the message sent ended with one extra line: "(Repository root: c:\Users\mmiha\Programming\Dayflow. Task paths are relative to docs/tasks/2026-12-06-navigation-task-checklists/. Source paths are under apps/mobile/composeApp/src/commonMain/kotlin/app/dayflow/.)"
- D009 (agents/009-test-writer-prompt.md): the message sent ended with one extra line: "(Repository root: c:\Users\mmiha\Programming\Dayflow. Task paths are relative to docs/tasks/2026-12-06-navigation-task-checklists/.)"
- D006, D007: sent exactly as saved.

- 2026-12-07: D026's recorded result (`agents/026-test-writer-result.md`) is the agent's short follow-up after a helper notification; its complete build report is preserved verbatim in `evidence/006-d026-full-report.md` (same transcript). Both state exit 0, 1402 host tests, 0 failures, no files changed.

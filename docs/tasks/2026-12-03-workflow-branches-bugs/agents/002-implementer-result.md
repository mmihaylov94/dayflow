Implemented only tools/workflow/start-task.mjs.

- Added --branch reuse/create and --workflow feature|bug.
- Default branches remain fresh feat/YYYY-MM-DD-slug; bugs use bug/...
- Handles local, origin-only, ahead and fast-forward cases; refuses divergence, dirty work, protected default names and conflicting --base.
- Routes bug sessions to /dayflow-bug and records workflow/branch mode.
- Preserves explicit starting commits and refuses missing workflow or duplicate task records.
- No changes to the active UI checkout.

Validation: syntax check and all 17 existing tests passed. Independent tests should cover the new branch cases.

Created only tools/workflow/workflow.test.mjs.

17 tests passed, 0 failed with:
node --test tools/workflow/workflow.test.mjs

Coverage includes fresh-session arguments, exact prompt preservation, branch/base handling, dirty-tree protection, invalid inputs, duplicate records, missing workflow/Claude, interrupted-launch recovery, CLI file input, fingerprint freshness/stability, and validator restrictions.

Tests used temporary Git repositories and a stubbed Claude process. No network calls, real Claude sessions, or external publication. Temporary fixtures were cleaned after verifying their paths.

The initial run’s sole failure was the concurrent metadata rename to initial_state; after aligning that assertion, all passed. No unresolved helper defects found within this test scope.

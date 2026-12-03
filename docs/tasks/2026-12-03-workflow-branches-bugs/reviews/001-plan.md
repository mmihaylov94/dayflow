# Independent plan critique

Date: 2026-12-03. Agent: workflow_plan_critique (Codex).

Three points need making explicit; otherwise the plan is appropriately bounded.

1. **Medium — Enforce the bug-branch rule when --branch is supplied.** The outcomes allow reusing any named branch, while the user requires bug fixes to use bug branches. Reject a bug workflow targeting a non-bug/ branch rather than silently accepting it. Add a test for --workflow bug --branch feat/example.

2. **Medium — Existing ready PRs need a readiness reset.** Updating an existing PR differs from creating the draft PR described in dayflow-commit step 5. Before publishing further work, put an existing ready PR into draft; restore readiness only after the new head satisfies review and checks. Otherwise the PR can remain advertised as ready while the new changes are unverified.

3. **Medium — Define the bug workflow's substitute for critique evidence.** dayflow-commit step 2 currently requires plan-critique dispositions, and the test writer describes tests for a completed change. Explicitly accept a confirmed diagnosis, expected failing regression and short fix plan for ordinary bugs. Record the initial red test as successful reproduction evidence—not a passing delivery check—and still require it to turn green before committing. Otherwise the simplified workflow can either stall at delivery or accidentally conceal the initial failure.

The selected model/effort split, refusal of divergent branches, immutable task branch, and separate worktree all fit the request.

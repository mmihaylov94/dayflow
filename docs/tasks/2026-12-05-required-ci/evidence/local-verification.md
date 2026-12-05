# Local verification

- Both workflows passed actionlint v1.7.12: go run github.com/rhysd/actionlint/cmd/actionlint@v1.7.12 -shellcheck= -pyflakes= .github/workflows/android-ci.yml .github/workflows/workflow-tools.yml (exit 0). ShellCheck/Pyflakes integrations were disabled; run scripts are unchanged.
- node tools/workflow/validate.mjs passed.
- git diff --check passed.
- Direct diff review confirmed only event lists/comments changed in executable configuration. Source-head checkout, stable check names, read-only permissions, main filter, draft coverage, matrix, test commands and concurrency remain intact. No job-level skipped-check workaround was introduced.
- Live ruleset read-back matched the intended update. Android plus both tooling jobs are bound to GitHub Actions app 15368; strict up-to-date policy, PR requirement, deletion/force-push protection and empty bypass list are unchanged. Before/after snapshots are adjacent.
- No app or tooling implementation changed. Full suites will run in hosted CI; they were not repeated locally. No device acceptance applies.
- PR #13 merged as f9662ef9651b50f06060dca17309511ae2859f7c after its current-head Android/Linux/Windows checks passed.
- Reviewed retarget behavior: the edit alone no longer runs CI; reopen or next commit starts missing checks. Documented explicitly.
- Direct Codex work; no Claude dispatches or token totals are available for this task.

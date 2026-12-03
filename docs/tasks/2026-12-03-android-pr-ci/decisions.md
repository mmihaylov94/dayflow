# Decisions

2026-12-03 - User: source branch checks before the PR closes, targeting main.

- Use pull_request with explicit head.sha checkout. Include edited so retargeting to main runs CI;
  no path filters/draft skip; cancel superseded runs for the same PR.
- One Android checks job avoids duplicate SDK/build work and gives a stable required-check name.
  The existing build task supplies tests, lint, compilation and APK assembly; no new quality framework.
- Use ubuntu-24.04, Temurin 21, SDK 37.1 and Build Tools 36.0.0 to match the current project.
- Resolve official releases to commit SHAs: checkout v7.0.1, setup-java v6.3.0, setup-gradle v6.4.1,
  setup-android v4.0.4 and upload-artifact v7.0.2. Gradle's basic cache provider avoids its newer
  default commercial provider; configuration-cache behavior stays unchanged.
- Check exported schema changes including untracked files. Upload only build/test reports for seven
  days, not databases, credentials or releases.
- Keep branch-rule activation separate and documented. No merge, push or repository setting mutation
  is authorized by this standalone implementation request. Hosted execution cannot yet be claimed.

2026-12-03 - Verification: actionlint/config checks and full local mobile build passed (98 tests).
Schema guard behavior checked on unchanged, modified and new files. Retain all PR events including
edited/ready to cover retargeting and review transitions without skipped required-job results.
Readiness to enforce merges remains separate from adding the workflow; no hosted result is claimed.

2026-12-03 - Publication authorized by prompts/003.md. This supersedes the initial local-only
delivery boundary; task.json preserves the original task identity and entry scope. Commit and push
feat/android-pr-ci, open a draft PR to main, fix any hosted failures, and mark ready only after
current-head checks pass. No merge or branch-rule change authorized.

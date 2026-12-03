# Coordinator review

2026-12-03. Reviewed workflow, official action metadata at the pinned SHAs, app build scripts and docs.
This was a Codex coordinator review, not an independent agent review.

No blocking findings in the reviewed scope.

- Trigger filters the target branch to main and checks out the source head SHA. Open/update/reopen,
  ready and edited events run while open; edited includes retargeting. No closed/post-merge trigger.
- Draft and docs-only PRs are not skipped. Stable Android checks name can be required after first run.
- Contents permission is read-only, checkout credentials are not retained, no user secrets/signing
  keys are referenced, and fork code is never executed under pull_request_target.
- Official action release SHAs and used inputs were verified. Node 24 actions use a hosted Ubuntu
  runner. Java 21 and explicit SDK packages match the repository. No configuration-cache opt-in.
- Full build runs current tests, lint, shared-source checks and debug/release assembly. Gradle
  --continue does not suppress failures. No continue-on-error masks failing checks.
- Schema guard catches tracked changes and newly generated untracked schemas. Actual shell block
  was exercised in a temporary Git repository for unchanged/changed/new cases.
- Reports use repository-root paths (action inputs do not inherit run working-directory), upload
  after failures when present, and expire after seven days. No databases or credentials are uploaded.
- Documentation distinguishes hosted activation, required merge rules and local validation. Corrected
  wording to exclude release signing, since Gradle's normal debug APK signing still happens.

Known limits: source-head checks do not test a synthetic merge with newer main. Device UI acceptance,
GitHub-hosted SDK/action provisioning and required-check settings are separate. No repo settings or
active UI work were changed. Metadata edits may rerun CI; correctness is preferred to skipped gates.

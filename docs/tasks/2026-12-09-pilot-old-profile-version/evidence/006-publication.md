# Publication observation (first head)

- Branch: feat/2026-12-09-pilot-old-profile-version, pushed with
  `git push -u origin HEAD:refs/heads/feat/2026-12-09-pilot-old-profile-version` (no force).
- Commit: feeb1485c436ba658b4d16b82cb5b70c243a535e ("Show the app version below Log out on the Profile page").
- Draft PR: https://github.com/mmihaylov94/dayflow/pull/28 (base main, isDraft true, state OPEN).
- CI on feeb1485: workflow "Dayflow CI" (pull_request), run https://github.com/mmihaylov94/dayflow/actions/runs/48346461389. Check **Android checks**:
  COMPLETED / SUCCESS. Saved observations: [ci/001/](ci/001/).
- ci-readiness ([ci/001/readiness.json](ci/001/readiness.json)): decision `pending`, ci_state
  `success`. The only reason is `head-recheck-missing`, the re-fetch of headRefOid required
  just before `gh pr ready`. By pilot instruction the PR is **not** marked ready, so that step is
  not taken.
- Not merged and not marked ready (pilot instruction: "Leave the pull request as a draft: do not
  mark it ready and do not merge it").
- An audit closure commit follows this observation. The CI result for its head is reported in the
  PR body and the final chat response, not in this file.

# Implementer repair round 1 (D010, resume W-impl)

Apply these accepted review findings (reviews/002-review-dispositions.md; details in
agents/007-reviewer-result.md) in your owned files only:
1. PlannerText.kt: move `versionLabel` and its `// Profile page (D-75)` heading to the end of the
   function section so it no longer appears to head the week-picker/subtask helpers.
2. ProfileScreen.kt: update the comment "so Log out sits at the bottom" to say Log out and the version
   caption sit at the bottom. No behavior change.
3. docs/DECISIONS.md D-75 Reason column: follow the D-74 pattern — "Owner request (task
   2026-12-09-pilot-old-profile-version). Implemented; verification: see the task audit
   (docs/tasks/2026-12-09-pilot-old-profile-version); no spoken TalkBack." (a relative link is fine).
4. docs/DESIGN.md line ~45 status paragraph: point to the task audit for check and device results
   rather than claiming or omitting results; keep spoken TalkBack as not run. Do not claim manual
   acceptance or CI passed.
Do not run Gradle (the coordinator re-runs checks). Report the exact changes.

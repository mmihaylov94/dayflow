# Code review and docs-draft dispositions (round 1)

Sources: agents/007-reviewer-result.md (independent review), agents/008-docs-drafter-result.md
(docs draft: no patch needed). Checks for snapshot a0a9396e: evidence/002-verification.json (current,
passed; sha256 db02e1dc…). Coordinator decisions; no user answers available.

| Finding | Disposition | Owner / reason |
|---|---|---|
| M1 200% test uses assertIsDisplayed | Accept | W-tests: `assertCompletelyVisible(minTopPx = 0, maxBottomPx = bottom, name = "version caption")`. |
| m1 no ContentDescription/Heading assertions | Accept | W-tests: add keyNotDefined for ContentDescription and Heading. |
| m2 status wording | Accept | W-impl: D-75 Reason gets "Implemented; verification: see the task audit" (D-74 pattern) and DESIGN.md:45 points to the task audit for check results instead of embedding them, so no post-verification prose edit is needed. |
| Nit PlannerText heading placement | Accept | W-impl: move `versionLabel` + heading to the end of the function section. |
| Nit PlannerTextTest section placement | Accept | W-tests: move the block out of the shortcuts section with heading `// Profile version caption (AC-TF11, D-75)`. |
| Nit assertTrue(!…) | Accept | W-tests: use assertFalse. |
| Nit "Log out at the bottom" wording | Partly accept | W-impl: fix the code comment in ProfileScreen.kt (Log out and the caption sit at the bottom). Docs (DESIGN.md:14, V1_SPEC.md:272) already say the caption is below Log out; Log out remains the bottom row, so no doc change. |
| Pre-existing decision ranges | Reject (out of scope) | Docs drafter: D-74 was not added to those summaries either; D-75 extends D-60, not the D-70..D-73 change. Left unchanged. |
| Docs draft: no patch | Accept | No docs-updater APPLY pass needed. |

Repair round 1 of at most 2. Both writers resumed with disjoint files; neither runs Gradle; the
coordinator re-runs affected checks on the new snapshot.

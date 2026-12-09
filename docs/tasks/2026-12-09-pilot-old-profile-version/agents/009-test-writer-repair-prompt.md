# Test writer repair round 1 (D009, resume W-tests)

Apply these accepted review findings (reviews/002-review-dispositions.md; details in
agents/007-reviewer-result.md) in your owned files only:
1. ProfileSemanticsAcceptanceTest.kt 200% test: replace the caption's `assertIsDisplayed()` with
   `caption.assertCompletelyVisible(minTopPx = 0, maxBottomPx = bottom, name = "version caption")`
   (use the existing helper exactly as the row assertions do), keeping the window-width check.
2. Same file, caption test: also assert `SemanticsMatcher.keyNotDefined(SemanticsProperties.ContentDescription)`
   and `SemanticsMatcher.keyNotDefined(SemanticsProperties.Heading)`.
3. Same file: `assertTrue(!logOutText.contains("Version"), …)` → `assertFalse(…)` (import if needed).
4. PlannerTextTest.kt: move the version test block out of the "Planner, picker and subtask shortcuts"
   section into its own section headed `// Profile version caption (AC-TF11, D-75)` so the AC-TF55/56/58
   tests stay under their original heading.
Do not run Gradle (the coordinator re-runs checks). Report the exact changes.

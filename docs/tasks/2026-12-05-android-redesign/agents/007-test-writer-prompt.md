Assignment: D007, dayflow-test-writer, W-tests, new, tests against integrated code

Goal and done condition: write the planned tests for the redesign against the now-stable integrated product code. Done when the tests exist, compile and pass, or you report a product defect separately.

State: branch feat/2026-12-05-android-redesign, base 90fa682. Implementer is finished (no other writer active). Product files are stable.

Decisions: plan 002 step 7 (docs/tasks/2026-12-05-android-redesign/agents/003-planner-result.md, "Step 7 (tests)") and plan 001 step 7 (agents/001-planner-result.md). CR-9: type the expected hex values yourself from docs/DESIGN.md "Color, type and dimensions" table and the plan 002 T1 table — do not copy from the implementation. Theme interface: apps/mobile/composeApp/src/commonMain/kotlin/app/dayflow/theme/DayflowTheme.kt (DayflowColors, LightDayflowColors, DarkDayflowColors, dayflowColorScheme, LocalDayflowColors, DayflowTextStyles, DayflowTheme). T-01 keeps PlannerText.NOTES_INDICATOR; PlannerText.BACK == "Back" was added.

Write:
1. New apps/mobile/composeApp/src/commonTest/kotlin/app/dayflow/theme/DayflowThemeTest.kt: exact DESIGN.md light/dark role values; ColorScheme mapping (primary/onPrimary, surface=background, onSurface, onSurfaceVariant=secondary text, outline=control outline, outlineVariant=divider, error, inverseSurface=onSurface, inverseOnSurface=surface, inversePrimary=other theme's primary, errorContainer/onErrorContainer/surfaceVariant per plan 002 T1); WCAG contrast computed in the test (relative luminance), ≥4.5:1 for onSurface/surface, secondaryText/surface, onHeader/header, headerSecondary/header, onPrimary/primary, inverseOnSurface/inverseSurface, onErrorContainer/errorContainer, onSurfaceVariant/surfaceVariant; ≥3:1 for controlOutline/surface, primary/surface, error/surface, inversePrimary/inverseSurface, error and primary on surfaceVariant; both themes. Optionally DayflowTextStyles sizes (24/32 semibold week action, 18/24 semibold category, 14/20 medium count with tnum) if cheaply testable.
2. Edit apps/mobile/composeApp/src/commonTest/kotlin/app/dayflow/planner/PlannerTextTest.kt: BACK == "Back"; keep NOTES_INDICATOR covered.
3. Optional only if cheap: PlannerIcons.forCategory returns six distinct icons of 24 dp.

Ownership: only those two test files (plus an optional new icon test file under commonTest/.../planner/). No product, build or doc edits; report product defects instead.

Checks: you hold the check slot. From apps/mobile run ./gradlew :composeApp:testAndroidHostTest once your tests are written (iterate as needed). Do NOT run the full build; the verification wave will.

Return: outcome; changed paths; tests added (names); check command and result counts; any product defects found (with evidence); gaps.

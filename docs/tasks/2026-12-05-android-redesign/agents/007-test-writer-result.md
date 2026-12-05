**Outcome:** The tests are written, compile and pass. I found no product defects.

**Paths**
- New: `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonTest\kotlin\app\dayflow\theme\DayflowThemeTest.kt`
- Edited: `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonTest\kotlin\app\dayflow\planner\PlannerTextTest.kt`
- New (optional): `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonTest\kotlin\app\dayflow\planner\PlannerIconsTest.kt`

I made no product, build or doc edits.

**Tests added**
- `DayflowThemeTest` (16 tests). I typed the expected hex values from DESIGN.md and plan 002 T1, not from the implementation.
  - **Palette values:** `lightPaletteMatchesDesignTable` and `darkPaletteMatchesDesignTable`.
  - **ColorScheme mapping:** `lightSchemeMapsPaletteOntoMaterialRoles` and `darkSchemeMapsPaletteOntoMaterialRoles`. Each checks:
    - primary and onPrimary.
    - surface equal to background.
    - onSurface equal to onBackground.
    - all five surfaceContainer roles equal to surface.
    - onSurfaceVariant, outline, outlineVariant and error.
  - **Inverse, error-container and surfaceVariant roles:** `lightInverseAndErrorContainerRolesAreExplicit` and `darkInverseAndErrorContainerRolesAreExplicit`.
  - **Derived roles:** `inversePrimaryIsTheOtherThemesPrimary`, plus `snackbarAndBannerRolesDifferFromTheMaterialBaseline`, which checks 12 role pairs against `lightColorScheme()` and `darkColorScheme()`.
  - **Contrast:** `lightTextPairsMeetNormalTextContrast` and `darkTextPairsMeetNormalTextContrast` check the eight 4.5:1 pairs. `lightControlsMeetNonTextContrast` and `darkControlsMeetNonTextContrast` check the six 3:1 pairs. Contrast is computed in the test from WCAG sRGB luminance. `contrastHelperMatchesKnownWcagValues` guards that helper.
  - **Text styles:** `weekActionIs24Over32SemiBold`, `categoryNameIs18Over24SemiBold` and `countIs14Over20MediumWithTabularNumerals`.
- `PlannerTextTest` (12 tests in total): I added `editorBackAndNotesIndicatorLabelsAreExact`, which checks `BACK == "Back"` and `NOTES_INDICATOR == "Notes"`.
- `PlannerIconsTest` (3 tests):
  - `everyCategoryHasItsOwnIcon` checks that the six category icons have distinct names and distinct path data.
  - `categoryIconsAre24DpWithContent`.
  - `controlIconsAre24Dp`.

**Check**
- I ran `./gradlew :composeApp:testAndroidHostTest` from `apps/mobile` on Windows with Git Bash. It reported BUILD SUCCESSFUL in 30s.
- Across all suites the result was 325 tests, 0 failures, 0 errors and 0 skipped. The three suites above ran 16, 12 and 3 tests.
- The output contained only existing `ExperimentalCoroutinesApi` opt-in warnings from older test files.
- I did not run the full build, as instructed.

**Gaps**
- I did not run the RED-demonstration (mutation) check on the theme tests. These are new tests of new behavior, not a regression for an existing defect.
- The tests cover colors, text styles and icon metadata. Layout, contrast on rendered controls and the 640 dp width cap are not covered, because no Compose UI test framework is in the project. Those stay on the manual acceptance list.
- `DayflowTypography`, the 20/28 `titleLarge` override, is private, so I did not test it.
- Contrast for `headerSecondary` on a pressed or disabled state is not covered. The tests check only the pairs you listed.

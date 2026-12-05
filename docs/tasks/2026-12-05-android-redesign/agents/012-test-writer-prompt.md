Repair round 1 for the Dayflow redesign (same task). Test files only.

The implementer is changing `WeeklyPlannerScreen.kt` and `TaskEditorScreen.kt` in parallel. Do not touch product files, and do not run Gradle until I tell you the snapshot is frozen.

Dispositions are in `docs/tasks/2026-12-05-android-redesign/decisions.md` under "Review and device dispositions". Reviewer findings are in `agents/009-reviewer-result.md`.

1. **R-3:** in `commonTest/.../theme/DayflowThemeTest.kt`, assert at least 4.5:1 (normal text) in both themes for:
   - primary on surface
   - error on surface
   - inversePrimary on inverseSurface

   Raise the existing 3:1 checks for these pairs or add them to `assertNormalText`. Do not weaken any other assertion.
2. **R-6:** in `PlannerIconsTest.kt`, assert `PlannerIcons.ArrowBack.autoMirror` is true.
3. **Short-window editor (T-09):** the editor's new short-window behaviour is Compose layout with no automated UI test harness in this repo. If the implementer extracts a pure helper (for example a threshold predicate in commonMain), I will ask you to cover it once the snapshot is frozen. Do not guess its name now.

**Report:** the tests you added or changed, with line ranges. Then wait for my run instruction: you remain the sole Gradle runner for the full `./gradlew build` on the frozen snapshot.

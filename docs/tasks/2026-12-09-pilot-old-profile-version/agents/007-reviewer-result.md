# Code reviewer result (D007, W-review ac727727f589bc05e) — completed

Actual report as returned in the completion notification:

---

## Review — Profile version caption (snapshot a0a9396e…)

**Scope note:** My tools are Read/Glob/Grep only, so I could not run `git diff` or recompute the fingerprint. I reviewed the current working-tree contents of the 14 files `git status` lists as modified (they match the plan's ownership; no stray files). If the coordinator confirms the diff matches the fingerprint, the findings below apply.

### Blocker
None in the code.

### Major
**M1. The 200% test checks "displayed", not "fully displayed".** `ProfileSemanticsAcceptanceTest.kt:173-180` — the rows use `assertCompletelyVisible(minTopPx = 0, maxBottomPx = bottom, …)` (line 164), but the caption only gets `assertIsDisplayed()` (line 175), which passes even when partly clipped. Plan criterion 8 says "fully displayed", and the class KDoc (line 36) claims "reachable, whole and inside the window width". The caption is the last element, so the most likely to be clipped (e.g. if `heightIn(min = maxHeight)` became a fixed height, this would still pass). **Fix:** replace line 175 with `caption.assertCompletelyVisible(minTopPx = 0, maxBottomPx = bottom, name = "version caption")`.

### Minor
**m1. Plan criterion 6 is only partly asserted.** The device test checks no click action and no Role, but not "no content description" or "no heading". A later content description would change what TalkBack reads with nothing catching it. **Fix:** after line 139, add `caption.assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.ContentDescription))` and the same for `SemanticsProperties.Heading`.

**m2. Status wording must reflect actual results.** `docs/DESIGN.md:45` says the host and device tests "are part of the same task" without results, listing only manual acceptance and spoken TalkBack as not run — accurate for now but must be updated with what actually ran before the final head. The D-75 Reason column (`docs/DECISIONS.md:83`) has no status, unlike D-72..D-74's "Implemented; …" pattern — add status (verification pending/done).

### Nit
- `PlannerText.kt:244-246` — `versionLabel` and its `// Profile page (D-75)` heading sit between week-picker helpers `selectedWeek` and `weekRowLabel`, so the heading appears to cover `weekRowLabel`, `subtaskLabel`, `removeSubtaskLabel`, etc. Move it to the end of the function section.
- `PlannerTextTest.kt:154-160` — the new section sits inside "Planner, picker and subtask shortcuts", so the AC-TF55/56/58 tests (lines 163, 171, 178) now fall under "Profile version caption". Move it out, headed `// Profile version caption (AC-TF11, D-75)`.
- `ProfileSemanticsAcceptanceTest.kt:146` — `assertTrue(!logOutText.contains("Version"), …)` reads better as `assertFalse(…)`.
- "Log out at the bottom" wording in `ProfileScreen.kt:77` ("so Log out sits at the bottom"), `DESIGN.md:14` and `V1_SPEC.md:272` — Log out and the caption are now pinned together with the caption lowest; optional rewording.
- Pre-existing, out of scope: `AGENTS.md:11` decision ranges stop at D-73 (D-74 already missing before); the implementer reports the same for README line 5 and `docs/ROADMAP.md`.

### Verified correct
- Shared code has no Android APIs: `App.kt` and `ProfileScreen.kt` take a plain `String`; the only `BuildConfig` reference is `MainActivity.kt:105` (same package `app.dayflow`, no import needed).
- `versionName` threading: `App` required (`App.kt:104`); positional `PlannerRoot` call in the right slot (`App.kt:121` vs parameter order 131-141); `ProfileScreen` by name (`App.kt:408`); `MainActivity` passes `BuildConfig.VERSION_NAME`; `AcceptanceSupport.kt:51,67` passes `TEST_VERSION_NAME`. No other `App(`/`ProfileScreen(` callers, no previews.
- Caption is a standalone plain `Text` in the outer Column, outside `ProfileRow`, with no semantics/clickable/contentDescription (`ProfileScreen.kt:101-108`); `bodySmall`, `onSurfaceVariant` (mapped to `secondaryText`, `DayflowTheme.kt:81`), centered, full width, 8 dp top.
- Layout: `Spacer(weight(1f))` stays above Log out so Log out + caption sit together at the bottom; `ListScreen` keeps content above the bottom bar (`ListScreen.kt:37,80`).
- Gradle: `buildFeatures { buildConfig = true }` in `androidApp` only (`build.gradle.kts:28-31`); `versionName` unchanged.
- Host test catches prefix changes, trimming or a dropped suffix (`"1.2.0-beta.1"`).
- Device test should compile as written (APIs used exist; imports present; `TEST_VERSION_NAME` same package); not compiled by me. It catches: caption removed/hidden (count 0), duplicated (count 2), clickable, given a Role, merged into Log out (caught twice: Role.Button and Log out's text containing "Version"), placed above Log out. Centering and colour are not automated — manual screenshots must cover criteria 1, 2 and 9.
- Docs consistent with code: D-75 separates the prompt's requirements from labeled implementation defaults, extends D-60 (untouched); AC-TF11 `(H, D, M)`; ARCHITECTURE line 89 and 96; README 128 and 160; prototype caption inside `.profile-logout`; IMPLEMENTATION_PLAN.md has no Profile wording.

### Gate
Open: no check results received yet. To close it I need actual outcomes of host tests and checkSharedSources; full `./gradlew.bat build` (incl. `assembleAndroidDeviceTest`, confirming device-test compilation); `ProfileSemanticsAcceptanceTest` on emulator-5554; manual acceptance (light, dark, 360 dp at 200%, landscape scrolled to bottom, uiautomator dump, `dumpsys package` `versionName=0.1.0`); required CI on the draft PR. Spoken TalkBack expected as not run.

usage: subagent_tokens 114464, tool_uses 52, duration_ms 277490

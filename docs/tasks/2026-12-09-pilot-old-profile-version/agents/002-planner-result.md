# Planner result (D002, resumed W-planner a7b31609aa314afe0) — completed

Actual report as returned in the completion notification (the notification XML-escaped `<`/`>`;
they are restored here). The background output file was empty.

---

# Plan: show the app version on the Profile page

Task `2026-12-09-pilot-old-profile-version`, feature workflow, branch `feat/2026-12-09-pilot-old-profile-version` (base `origin/main` d6c3ae0). Drafted from the files already read; items not confirmed are marked **UNVERIFIED**.

## Goal
Below "Log out" on the Profile tab, show a small centered caption "Version <versionName>" (e.g. "Version 0.1.0") in the secondary text color. The value is the Android app's `versionName` from `apps/mobile/androidApp/build.gradle.kts` (currently `"0.1.0"`), reaching shared code only as a `String` parameter. Text lives in `PlannerText` with a host test. Plain text: read once by TalkBack, not a button. Update the Profile docs.

## Exclusions
- No `versionCode`, build number, git hash or build type in the caption.
- No tap/long-press/copy action on the caption; no About screen.
- No change to the `versionName` value, no CI/workflow changes, no localization infrastructure (PlannerText stays English-only).
- No runtime `PackageManager` lookup, no custom Gradle codegen task.
- No other Profile row/card/navigation/disabled-state changes.
- No rewrite of the already stale PRODUCT_SPEC FR-18/FR-22 "Profile menu" wording (reported as pre-existing drift, not fixed).
- Never merged; the draft PR stays draft (per prompt).

## Acceptance criteria
1. On Profile, a single text node reading exactly `Version 0.1.0` appears directly below the Log out row, horizontally centered within the Profile content column.
2. It uses `MaterialTheme.colorScheme.onSurfaceVariant` (which `DayflowTheme` maps to `secondaryText`, #60545C light / #D3C3CD dark) and a small text style (`MaterialTheme.typography.bodySmall`).
3. The displayed value equals the installed APK's `versionName`; it comes from `BuildConfig.VERSION_NAME` in `MainActivity`, not a duplicated literal in shared code. Verified with `adb -s emulator-5554 shell dumpsys package app.dayflow` (`versionName=0.1.0`).
4. Shared source sets reference no Android APIs: `ProfileScreen` and `App` receive a plain `String`; `checkSharedSources` passes.
5. `PlannerText.versionLabel(versionName)` returns `"Version " + versionName` verbatim (e.g. `"0.1.0"` → `"Version 0.1.0"`, `"1.2.0-beta.1"` → `"Version 1.2.0-beta.1"`), proven by a `commonTest` host test.
6. Accessibility: the caption has no click action, no Role, no content description, no heading/state semantics, and is not merged into the Log out row; exactly one node carries the text, so TalkBack reads it once as plain text. Log out keeps its existing semantics (disabled button, no click action).
7. Existing Profile behavior is unchanged: all `ProfileSemanticsAcceptanceTest` assertions still pass, including "Log out is the last row below every other row" (the caption is not a row).
8. At 360 dp width and 200% font scale, the caption is reachable by scrolling, fully displayed and within the window width.
9. Light and dark themes both show the caption legibly.
10. Docs listed below describe the caption and its source; D-75 recorded; prototype Profile canvas shows the caption.
11. Verification commands below pass on the final head; required **Android checks** CI is green on the draft PR; manual acceptance evidence (screenshots + uiautomator dump) recorded.

## Settled interface
```kotlin
// PlannerText.kt (Profile section, next to LOG_OUT)
/** The Profile page's caption under Log out: "Version 0.1.0" (D-75). */
fun versionLabel(versionName: String): String = "Version $versionName"

// ProfileScreen.kt — new required parameter, appended last
@Composable
fun ProfileScreen(
    snackbarHostState: SnackbarHostState,
    backHandler: PlatformBackHandler,
    onBack: () -> Unit,
    onSelectTab: (PlannerTab) -> Unit,
    onOpenLists: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenReview: () -> Unit,
    versionName: String,
)

// App.kt — new required parameter after backHandler, before defaulted ones; PlannerRoot gets the same
fun App(
    tasks: TaskOperations,
    lists: ListOperations,
    drafts: EditorDraftStore,
    backHandler: PlatformBackHandler,
    versionName: String,
    dateChangeEffect: PlatformDateChangeEffect = {},
    ...
)
```
`versionName` is required (no default) on both `App` and `ProfileScreen`, mirroring the "no English fallback in production" pattern for host-supplied values and ensuring no host silently shows a blank caption. Consequence: the device-test host `AcceptanceSupport.startApp` must pass a value, or `assembleAndroidDeviceTest` (part of `build`) fails to compile.

## How the version reaches the Android host
**Choice: `BuildConfig.VERSION_NAME`.** Add `buildFeatures { buildConfig = true }` to `androidApp/build.gradle.kts` and read it in `MainActivity` (namespace `app.dayflow` → `app.dayflow.BuildConfig`, same package as `MainActivity`, no import needed; `composeApp` uses namespace `app.dayflow.composeapp` and keeps buildConfig off, so no class clash).

Why:
- Compile-time, non-null, single source of truth (`defaultConfig.versionName`).
- `PackageManager.getPackageInfo` alternative needs an API 33+ branch (`(String, int)` overload deprecated from 33; minSdk 26), returns a nullable `versionName`, and does IPC in `onCreate`.
- A custom generated constant would add Gradle code beyond one DSL line.

Build/CI impact: this is a Gradle configuration change, so the gradle-config rule applies and a full `./gradlew.bat build` must run locally once on the final head. CI already runs `./gradlew --no-daemon --stacktrace --continue build` (`.github/workflows/android-ci.yml`), so CI cost is unchanged. **UNVERIFIED:** that the AGP 9 DSL accepts `buildFeatures { buildConfig = true }` without warnings — the implementer must confirm via the build.

## Code map
| File | Change |
|---|---|
| `apps/mobile/androidApp/build.gradle.kts` | In `android { }`, add `buildFeatures { buildConfig = true }` with a one-line comment (supplies `VERSION_NAME` to the Profile caption). `versionName` unchanged. |
| `apps/mobile/androidApp/src/main/kotlin/app/dayflow/MainActivity.kt` | Pass `versionName = BuildConfig.VERSION_NAME` in the `App(...)` call inside `setContent`. |
| `apps/mobile/composeApp/src/commonMain/kotlin/app/dayflow/App.kt` | Add `versionName: String` to `App` and `PlannerRoot`; thread it through; pass to `ProfileScreen` in the `PlannerDestination.Profile` branch (~line 396). Mention it in the KDoc host-inputs list. |
| `apps/mobile/composeApp/src/commonMain/kotlin/app/dayflow/planner/PlannerText.kt` | Add `fun versionLabel(versionName: String)` in the Profile section after `LOG_OUT`. |
| `apps/mobile/composeApp/src/commonMain/kotlin/app/dayflow/planner/ProfileScreen.kt` | Add `versionName` param. After `ProfileRow(PlannerText.LOG_OUT, …)`, add a plain `Text(PlannerText.versionLabel(versionName), style = bodySmall, color = onSurfaceVariant, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))`. No `semantics`/`clickable`/`contentDescription`; outside `ProfileRow`. Keep the `Spacer(weight(1f))` above Log out so Log out + caption sit together at the bottom of a page at least one viewport tall. Update KDoc. |
| `apps/mobile/composeApp/src/commonTest/kotlin/app/dayflow/planner/PlannerTextTest.kt` (test writer) | Add `theVersionCaptionIsVersionFollowedByTheVersionNameVerbatim` covering `"0.1.0"` and `"1.2.0-beta.1"`. |
| `apps/mobile/composeApp/src/androidDeviceTest/kotlin/app/dayflow/acceptance/AcceptanceSupport.kt` (test writer) | `startApp` passes a fixed test value, e.g. `versionName = TEST_VERSION_NAME` with `const val TEST_VERSION_NAME = "0.0.0-test"`. Required for compilation. |
| `apps/mobile/composeApp/src/androidDeviceTest/kotlin/app/dayflow/acceptance/ProfileSemanticsAcceptanceTest.kt` (test writer) | New test: exactly one node with `PlannerText.versionLabel(TEST_VERSION_NAME)` (`onAllNodesWithText(...).assertCountEquals(1)`), displayed, `assertHasNoClickAction()`, no `Role` (`SemanticsMatcher.keyNotDefined(SemanticsProperties.Role)`), its top ≥ Log out's bottom; Log out's text does not include "Version". Extend the 360 dp / 200% test so the caption scrolls into view, is fully displayed and within window width. Update class KDoc. |

## Ownership
- **Implementer:** the four production files above plus all docs/prototype listed below. Owns the Gradle change and the full `build` run.
- **Test writer:** `PlannerTextTest.kt`, `AcceptanceSupport.kt`, `ProfileSemanticsAcceptanceTest.kt`. Does not touch production code or docs.
- **Ordering:** the required `App` parameter breaks `AcceptanceSupport.kt` until the test writer lands; the full `build` must run only on a head containing both. Host tests (`commonTest`) are independent.

## Verification route
| Rule | Why it applies | Commands (cwd `apps/mobile`) |
|---|---|---|
| shared-kotlin | `PlannerText` formatting | `./gradlew.bat :composeApp:testAndroidHostTest --tests 'app.dayflow.planner.PlannerTextTest'` then `./gradlew.bat :composeApp:checkSharedSources` |
| shared-ui | `ProfileScreen`, `App` | `./gradlew.bat :composeApp:testAndroidHostTest` (full), `./gradlew.bat :androidApp:assembleDebug` |
| gradle-config | `buildFeatures` in androidApp | `./gradlew.bat build` once on the final head (covers lint, release assemble, shared check, host tests and `assembleAndroidDeviceTest`) |
| prose | docs/prototype | Diff, factual and link review: D-75 cross-references, AC-TF11 wording, prototype still opens and renders the Profile canvas |

Gradle commands sequential (exclusive group `gradle`).

**Manual acceptance (android-ui) on emulator-5554 (Dayflow_API_32, API 32)** per `docs/ANDROID_UI_VERIFICATION.md`:
1. `ANDROID_SERIAL=emulator-5554 ./gradlew.bat :androidApp:installDebug`; confirm `adb -s emulator-5554 shell dumpsys package app.dayflow` shows `versionName=0.1.0`. Do not clear app data.
2. Open Profile tab; `adb -s emulator-5554 exec-out screencap -p` → light theme, default size, showing the caption centered under Log out in secondary color.
3. Dark mode (`adb shell cmd uimode night yes`) screenshot; restore `night no`.
4. 360 dp width + 200% text (`adb shell wm size`/`wm density` or `settings put system font_scale 2.0`), scroll to bottom, screenshot; restore all settings.
5. `adb shell uiautomator dump` on Profile: caption is its own node with `clickable=false`, text "Version 0.1.0", not part of the Log out node. (Supporting evidence, not proof of semantics.)
6. Run the device class: `assembleAndroidDeviceTest`, install test APK, `am instrument -w -r -e class app.dayflow.acceptance.ProfileSemanticsAcceptanceTest app.dayflow.composeapp.test/androidx.test.runner.AndroidJUnitRunner` on emulator-5554; pull `/sdcard/Download/dayflow-acceptance/`; uninstall `app.dayflow.composeapp.test` afterwards.
7. Spoken TalkBack: **not run** unless possible — report as NOT RUN, consistent with the project's deferred spoken-TalkBack status; "read once" is backed by the single-node assertion + dump.

Evidence saved under `.dayflow/` / task evidence.

## Docs to update
- `docs/task-flow-prototype.html` (design changes first, D-59): in `profile()` (~line 432) add `<p class="profile-version">Version 0.1.0</p>` after the logout div, inside `.profile-page`; CSS `.profile-version{margin:0;text-align:center;font-size:12px;color:var(--muted)}`. **UNVERIFIED** exact placement relative to `.profile-logout{margin-top:auto}` and the page's 14px gap — must sit directly under Log out.
- `docs/DESIGN.md` line 14 ("Current design reference", Weekly/Inbox/Profile bullet): add "Below Log out, a small centered caption 'Version {versionName}' in secondary text, plain text with no action (D-75)." Add one implementation/verification status line in the "Owner decisions and implementation status" area.
- `docs/V1_SPEC.md` AC-TF11 (line 272): add "Below Log out, a centered secondary-text caption 'Version {versionName}' from the Android versionName (D-75), plain text with no click action or role." Keep tag `(D, M)` + `H` for the PlannerText host test.
- `docs/DECISIONS.md`: new Confirmed row **D-75** — Profile version caption: text, color, placement; value from Android `versionName` via `BuildConfig.VERSION_NAME`, plain `String` parameter into shared `App`/`ProfileScreen`. Reason: owner request (task 2026-12-09-pilot-old-profile-version); `bodySmall` / 8 dp spacing are implementation defaults. Update "Updated 2026-12-08" → 2026-12-09. (Confirmed D-74 is the last Confirmed row.)
- `docs/ARCHITECTURE.md` line 96 ("Android wiring"): add that `MainActivity` passes `BuildConfig.VERSION_NAME` to `App` (buildConfig enabled in androidApp only).
- `README.md` line 128: add "and shows the app version below Log out"; line 160: optionally note "and the version caption" in the `ProfileSemanticsAcceptanceTest` description.
- No change: AGENTS.md (Architecture rule already covers this), PRODUCT_SPEC.md (see Exclusions), CI.md, DATA_MODEL.md, ANDROID_UI_VERIFICATION.md.

## Risks
- **AGP 9 `buildConfig` DSL**: exact syntax/deprecation behavior **UNVERIFIED**; if rejected or warning-producing, fallback is `PackageManager` in `MainActivity` with an API 33 branch and a non-null fallback — record the change against D-75.
- **Compile coupling**: the required `App` param breaks the device-test source set until `AcceptanceSupport` is updated (ownership ordering above).
- **Layout**: Log out moves up by the caption height on short content; the "Log out is last row" assertion still holds because the caption isn't in its list. At 200% text the caption sits below the fold and must scroll into view (criterion 8).
- **Merged semantics**: placing the caption inside `ProfileRow` or a `mergeDescendants` parent would read it with Log out — explicitly forbidden in the code map.
- **Last AC-TF number**: **UNVERIFIED** (V1_SPEC line 332 not fully read); hence the choice to amend AC-TF11 rather than add a new AC.
- **Prototype**: hardcoded `0.1.0` drifts after version bumps — acceptable for a design artifact.
- **Emulator**: API 32; previous Profile device evidence was on API 26/36, so not directly comparable.

## Defaults chosen (no one can answer questions in this session)
1. **Host plumbing = `BuildConfig.VERSION_NAME`** (not `PackageManager`/generated constant) — compile-time, non-null, single source; CI already runs full `build`. Would have asked: "Is a Gradle change acceptable?"
2. **Required `versionName: String`** on `App` and `ProfileScreen` (no default, no nullable "hide when absent") — matches the no-fallback pattern for host values. Would have asked: "Should hosts without a version hide the caption?"
3. **Style `bodySmall`, color `onSurfaceVariant`, 8 dp above, centered with `fillMaxWidth` + `TextAlign.Center`** — "small" and "secondary" mapped to existing tokens; implementation defaults noted in D-75.
4. **Placement**: immediately under Log out inside the scrolling column, both pinned to the bottom by the existing weight spacer — literal reading of "below Log out".
5. **Function name `PlannerText.versionLabel(versionName)`**, verbatim formatting with no "v" prefix or trimming — matches the prompt's example.
6. **Decision entry D-75 (Confirmed, owner request) + prototype update** — warranted because it touches visible design (D-59) and adds a host input.
7. **Amend AC-TF11** rather than create a new AC — the caption is part of the Profile page criteria.
8. **Device-test value `"0.0.0-test"`** — so a test cannot pass by coincidentally matching the real version.
9. **Spoken TalkBack reported NOT RUN** unless feasible — semantics proven by device test + uiautomator dump, consistent with the project's existing deferral.
10. **PRODUCT_SPEC FR-18/FR-22 drift reported, not fixed** — out of scope for this request.

## Uncertainty / blockers
No blockers. The coordinator stopped exploration before I confirmed: AGP 9 `buildFeatures` syntax, the prototype's exact insertion point, the last AC-TF number, and the full ARCHITECTURE.md line 96 text — all marked UNVERIFIED above for the implementer to confirm. No files were edited.

Relevant paths: (absolute paths list in the original report: androidApp/build.gradle.kts, MainActivity.kt, App.kt, ProfileScreen.kt, PlannerText.kt, PlannerTextTest.kt, AcceptanceSupport.kt, ProfileSemanticsAcceptanceTest.kt, docs/DESIGN.md, docs/task-flow-prototype.html, docs/V1_SPEC.md, docs/DECISIONS.md, docs/ARCHITECTURE.md, README.md)

usage: subagent_tokens 105765, tool_uses 0, duration_ms 86485

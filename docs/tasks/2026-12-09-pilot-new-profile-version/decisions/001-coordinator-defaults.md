# Coordinator defaults (no one can answer questions in this session)

The prompt (prompts/001.md) says: "No one can answer questions in this session; decide reasonable defaults
yourself and record them." These are coordinator (agent) choices, not user decisions.

| ID | Question | Default chosen | Reason |
| --- | --- | --- | --- |
| C1 | Route | Lightweight (default) | No `--full` and no explicit request for the full workflow; one implementer slice covers code, test and docs. |
| C2 | How the Android host reads versionName | Enable `buildFeatures { buildConfig = true }` in `apps/mobile/androidApp/build.gradle.kts` and pass `BuildConfig.VERSION_NAME` from `MainActivity` | Compile-time value taken directly from `defaultConfig.versionName`; avoids the deprecated `PackageManager.getPackageInfo(String, Int)` call and runtime lookup failure handling. This makes the change a Gradle configuration change too (verification rule `gradle-config`). |
| C3 | Shared API shape | New required parameter `versionName: String` on `App` and on `ProfileScreen` (no default) | A required value means no host silently omits it; shared code receives a plain string and references no Android API. The device-test harness passes a fixed test string. |
| C4 | Caption text | `PlannerText.versionCaption(versionName: String): String = "Version $versionName"`, no trimming or blank handling | The request specifies only "Version <versionName>"; the host always supplies the Gradle value. |
| C5 | Caption style | `MaterialTheme.typography.bodySmall`, color `LocalDayflowColors.current.secondaryText` (the theme's secondary text color, also `onSurfaceVariant`), `TextAlign.Center`, full width, a small gap (8 dp) below Log out, still inside the scrolling column so Log out and the caption sit together at the bottom | "small centered caption ... in the secondary text color". |
| C6 | Accessibility | A plain non-clickable `Text` outside the Log out row's merged node, so TalkBack reads it once as text with no role or action | "The caption is not a button and is read once by TalkBack." |
| C7 | Docs in scope | `docs/V1_SPEC.md` (AC-TF11), `docs/DESIGN.md` (Profile description), the interactive prototype `docs/task-flow-prototype.html` (`profile()`; the design source per D-59), `docs/DECISIONS.md` (a new decision entry for this owner request), and any other doc line found to describe the Profile page contents (README, ARCHITECTURE, PRODUCT_SPEC) where the caption or the new parameter matters | "Update the docs that describe the Profile page." |
| C8 | Device test | Add an assertion to `ProfileSemanticsAcceptanceTest` (androidDeviceTest) that the caption is displayed below Log out, has no click action and no button role; compiled by `android-build` (`assembleAndroidDeviceTest`), not run by CI | Device semantic coverage alongside manual emulator acceptance on emulator-5554. |
| C9 | Delivery | Draft PR to `main`, wait for required CI ("Android checks") on the final head, leave it a draft, never merge | Prompt pilot setup. Draft-only is a narrower publication boundary than the default delivery; it is not an overridable configuration pointer, so it is followed manually and noted here. |

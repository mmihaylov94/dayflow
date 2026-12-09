# Plan critic result (D004, resumed W-critic af929ae1bd07ebdc9) — completed

Actual report as returned in the completion notification (XML escapes restored; the background
output file was not used).

---

No blockers. Two majors (docs-list gap and decision labeling), the technical route is sound. Evidence below is from files I read; I did not run a build. Items resting on general Android/AGP knowledge rather than repo evidence are marked.

## Major

**M1. Docs list misses the `App` signature in ARCHITECTURE.md.**
Evidence: `docs/ARCHITECTURE.md:89` ("Platform slots") spells out `App(tasks, lists, drafts, backHandler, dateChangeEffect, stopEffect, reminderAccess, openTaskRequest, onOpenTaskRequestHandled)`. The plan only edits line 96 ("Android wiring"). A new required `versionName` makes line 89 wrong, and AGENTS.md requires architecture docs to move with the change.
Correction: add `versionName` to the line-89 signature with a clause that it is a plain `String` supplied by the host; keep the line-96 wiring edit and the `App.kt` KDoc update.

**M2. D-75 as "Confirmed" bundles agent choices with the owner request.**
Evidence: `docs/DECISIONS.md:3` — Confirmed rows "come from the project discussion"; Proposed defaults "have not been separately approved". `questions/001-clarification.md` marks every item (BuildConfig route, required parameter, `bodySmall`/8 dp, test value) as an agent choice. The plan only labels `bodySmall`/8 dp as implementation defaults inside D-75. The file already uses the "implementation default" wording 6 times.
Correction: in D-75, confirm only what `prompts/001.md` says (caption "Version <versionName>" below Log out, centered, secondary color; value from Android `versionName` passed into `ProfileScreen` as a parameter; text in PlannerText; plain text read once). Label the BuildConfig route and the required/no-default parameter as agent/implementation defaults too (inline with the existing wording, or as a new P-37). Note that D-75 extends D-60 (`DECISIONS.md:68` "disabled Log out pinned at the bottom"); leave D-60 unchanged.

## Minor

**m1. `buildConfig = true` should be valid, build confirms.** `apps/mobile/gradle/libs.versions.toml:3` `agp = "9.4.1"` (the brief's `gradle/libs.versions.toml` doesn't exist at the repo root). `androidApp/build.gradle.kts:7-27` has no `buildFeatures`/`buildTypes`; `apps/mobile/gradle.properties` has only JVM args and code style — no DSL override. `ApplicationBuildFeatures.buildConfig` still exists in AGP 9 (general AGP knowledge, not repo evidence — `./gradlew.bat build` should confirm). No `versionNameSuffix`, so debug shows `0.1.0` and plan criterion 3 holds. No simpler route: `resValue` also needs a build feature in AGP 9, and PackageManager is the plan's own fallback. Keep the plan.

**m2. `App` callers are 2 external; `PlannerRoot` is called positionally.** All call sites: `MainActivity.kt:100`, `AcceptanceSupport.kt:59`, `App.kt:117` (`PlannerRoot`), `App.kt:396` (`ProfileScreen`). No previews, no host-test callers. `App.kt:117-120` calls `PlannerRoot(tasks, lists, drafts, backHandler, dateChangeEffect, …)` positionally — put `versionName` in the same slot as the declaration, or switch that call to named arguments (a wrong slot fails to compile, so low risk).

**m3. Existing semantics tests stay true; the caption is reachable.** `onNodeWithText(LOG_OUT)` matches exact text, and the row lists at `ProfileSemanticsAcceptanceTest.kt:43-44` don't include the caption, so the last-row test (98-110) and the 200% loop (135-143) are unaffected. The Column has `verticalScroll` + `heightIn(min = maxHeight)` and 16 dp bottom padding (`ProfileScreen.kt:75-83`), so `performScrollTo` reaches the caption. Keep the caption a direct child of the outer Column after line 97, below the weight spacer at line 96, so Log out and the caption sit together at the bottom. Update the class KDoc at 29-34.

**m4. TalkBack will read the caption as its own node.** Ancestors: Material3 `Surface` (`ListScreen.kt:71`), `Box`, `BoxWithConstraints`, scrolling Column — none merge children (that a non-clickable `Surface` doesn't merge is library knowledge, not checked here). Merging applies only on the row's own modifier (`ProfileScreen.kt:145`) and the card (`:111`), so a sibling `Text` stays separate. The plan's ban on wrapping in `ProfileRow` or a merging parent is correct.

**m5. Landscape missing from manual acceptance.** AC-106 (`docs/V1_SPEC.md:249`) covers Profile in landscape as well as 360 dp, 200% and dark. `docs/ANDROID_UI_VERIFICATION.md:12` asks for rotation when affected. The caption adds height below the pinned Log out. Correction: add a landscape screenshot scrolled to the bottom; cite AC-106 in the evidence.

**m6. Manual step 4 changes global emulator settings.** Record the original `wm size`, `wm density`, `font_scale` and `uimode` before changing them, then restore (`ANDROID_UI_VERIFICATION.md:17`). Alternatively rely on the `profile-360dp-200pct` screenshot `ForcedDisplayRule` already captures (`ProfileSemanticsAcceptanceTest.kt:146`) and do only a manual `font_scale 2.0` check. Step 6 matches `README.md:153-157`.

**m7. `versionLabel` placement in PlannerText.** Constants are grouped at the top with Profile constants at `PlannerText.kt:53-61`; functions start at line 232. Correction: put `versionLabel` in the function section (after line 231) with a Profile/D-75 comment, not among the `const val`s.

**m8. Resolving the plan's UNVERIFIED docs items.** The last AC is AC-TF63 (`V1_SPEC.md:332`). Amending AC-TF11 (`:272`, currently `(D, M)` → `(H, D, M)`) is fine; a sub-criterion `AC-TF11a (H, D, M)` follows the existing pattern (`:275`, `:291`) — either is acceptable. Make the README:160 update mandatory, not optional, since the plan extends that test. I checked every README.md and docs/*.md line containing "Log out" (README:128, :160, DECISIONS:68, DESIGN:14, V1_SPEC:272); apart from ARCHITECTURE:89 (M1) nothing else needs a change. README:5 and ROADMAP:8 are summaries and can stay. Not checked: IMPLEMENTATION_PLAN.md, DESIGN.md's "Owner decisions and implementation status" section, the CI workflow file, the exact prototype insertion point.

**m9. Verification route matches the config.** The rules match `kordrun.config.json:77-81`. `android-build` compiles device tests (`:29`), so the plan is right that it must run on a commit that includes the `AcceptanceSupport` change. `--tests` filters are allowed (`:45`). Evidence in `.dayflow/` (`:17`).

usage: subagent_tokens 72101, tool_uses 0, duration_ms 60179

# Dayflow Android app guidance

Applies to all work under `apps/mobile`. Read the root [AGENTS.md](../../AGENTS.md) first for product-wide scope, architecture rules, verification and publication; this file adds the Android-specific rules. The verified build, install and test commands are in the [README](../../README.md#mobile-app-setup). The Android build needs neither Node nor pnpm.

## Design source

For Android UI/UX work, also read the relevant sections of [docs/DESIGN.md](../../docs/DESIGN.md). Its "Current design reference" and the interactive prototype [docs/task-flow-prototype.html](../../docs/task-flow-prototype.html) are the design source for Android (D-59): use the prototype's phone canvas for layout, copy, states and interactions, and design changes there first. The rest of the guide is the earlier baseline and the implementation defaults, identified separately. Check its implementation status: a planned redesign is not delivered behavior. Historical comparison previews are exploratory; the written guide and confirmed decisions govern the selected design.

## Architecture

- Keep shared UI and business logic free of Android-specific imports. The `checkSharedSources` build task rejects `android.*` and `dalvik.*` references in shared source sets. It does not catch `java.*` or Android-only `androidx` APIs, so review those too.
- Keep persistence behind a repository; screen code must not directly access database tables.
- Keep reminder scheduling, alarms, notifications and permissions in Android code (`composeApp/src/androidMain/.../reminder` and `androidApp`); shared code holds only the pure planning rules and the access contract.
- Format week ranges only through `WeekRangeFormat` (an Android ICU implementation supplied once by `App`, with no English fallback in production), and keep the recoverable editor draft behind `EditorDraftStore` (D-62, D-66).
- Launch ViewModel writes that may carry pre-restore state with the data epoch (`DataEpoch`, D-147); `PlannerWriter` checks it inside the write transaction. It is the only way to write planner tables. Declare an all-or-nothing change with `group(...)` before its first write. Never use OR IGNORE, OR REPLACE or UPSERT on a synced table. A migration that rebuilds a synced table must recreate its triggers from `SyncSchema`.
- The root rules on stable IDs (never persist category enum ordinals), dates versus instants, data preservation through schema changes and minimal abstractions apply here too.

## Build channels

- Product flavors exist only in `androidApp` (D-194): `everyday` (`app.dayflow`, the owner's installed planner) and `dev` (`app.dayflow.dev`, "Dayflow Dev"). Never change the everyday application ID, name, icon or signing.
- Everyday has no `INTERNET`, no accounts and no new runnable component until V3-19 (D-166). Declare a dependency that adds any of them with `devImplementation`, and put its components in `androidApp/src/dev`.
- `:androidApp:checkMergedManifests` enforces this for every variant, in `check` and before an APK is packaged. Extending its everyday baseline needs the owner's approval.
- Build authorities, permissions and other device-wide names from `${applicationId}` or `packageName`, so both apps can be installed together.
- Accounts (V3-14) are dev only: `androidApp/src/dev` wires the HTTP engine, the Keystore store and Google through `createAccounts`, and `src/everyday` returns null. The manifest check also compares dev's network security config and backup rules with the approved list; change both together. The Google double exists only in `src/devDebug`; never reference it elsewhere.
- Synchronization (V3-15, V3-16) is dev only: `createSync` in `androidApp/src/dev` wires the engine and WorkManager, and `src/everyday` returns null. WorkManager is a `devImplementation` dependency; the manifest check keeps its components out of everyday.
- Migration and account restore (V3-17) are dev only and use the same wiring (`RoomMigrations`, `RoomAccountRestores`). Store a step before the request it is about, let only an answer with one of Dayflow's own codes decide, and never send a commit again after a cancel. Keep account files only in `files/sync` and `noBackupFilesDir/restore`, written through `AndroidPrivateDirectory`; a new place also needs the account wipe, the dev backup rules and the manifest check.
- The live two-client suite (`composeApp/src/androidHostTest/kotlin/app/dayflow/live`) runs through `android-host-tests` against a disposable local test backend and is skipped unless `-Ddayflow.live.backend=<url>` is passed. The comment on `LiveTest` in `LiveScene.kt` says how to start the backend and run it.
- Device tests of the week picker use a fixed local date, because the picker marks today with an outline and names it in that week's spoken label, in both apps.
- Channel configuration is `BuildChannelConfig` in `androidApp`; shared code must not read it directly.

## Verification

- Run the relevant checks from `apps/mobile` and report what actually ran, including limitations. Kordrun command IDs ([kordrun.config.json](../../kordrun.config.json)): `android-build` (`./gradlew build`: lint and assembly of both channels, merged-manifest check, shared-code check, host tests, device-test APK compile), `android-host-tests` (`:composeApp:testAndroidHostTest`), `android-shared-check` (`:composeApp:checkSharedSources`), `android-manifest-check` (`:androidApp:checkMergedManifests`), `android-assemble-debug` (`:androidApp:assembleEverydayDebug` and `:androidApp:assembleDevDebug`), `android-install-everyday-debug` (`:androidApp:installEverydayDebug`) and `android-install-dev-debug` (`:androidApp:installDevDebug`). Use [docs/V1_SPEC.md](../../docs/V1_SPEC.md) acceptance criteria and [docs/IMPLEMENTATION_PLAN.md](../../docs/IMPLEMENTATION_PLAN.md) verification guidance.
- Exercise UI changes on an emulator or authorized device using the [Android UI verification procedure](../../docs/ANDROID_UI_VERIFICATION.md). Builds and unit tests do not establish visible, usable or accessible UI.
- The Room schema is exported to `composeApp/schemas`, and the build regenerates it. After a build, `git status --porcelain --untracked-files=all -- composeApp/schemas` (run from `apps/mobile`) must be empty; CI fails the build on any difference, so review and commit intended schema exports.
- A change under `apps/mobile` runs the **Android checks** gate; see the [CI guide](../../docs/CI.md). The build and Room schema check run on draft PRs and every new source commit.
- Keep the README setup instructions aligned with the real build.

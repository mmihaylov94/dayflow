# Dayflow

Dayflow is a personal weekly task planner. The first release is a small, offline Android app: choose a week, organize tasks by category, and mark them complete.

**Status:** foundation stage. A minimal Android app in [apps/mobile](apps/mobile) builds and installs ([implementation plan](docs/IMPLEMENTATION_PLAN.md) step 1) and opens on the weekly planner (step 3, in progress). The shared category catalog, task-input validation, week calculations and an offline task repository with Room/SQLite storage exist, with host tests. The weekly planner UI is implemented (week navigation, collapsible category groups, category-first task creation, a task editor, completion, deletion and swipe actions). Milestone v1.1 is implemented: compact header, deadlines, due overview, recurrence, Inbox, review and rescheduling, completion history, one local reminder per task, and an adaptive and themed launcher icon with a native splash (schema v4). The v1.1 host tests pass, and the new flows were checked on Android 8.0 and 16 emulators on 2026-12-06 (time-zone and DST changes and notification denial are host-tested only). Lists (standalone Lists and reusable Checklist templates, scheduling an item as a task and importing task titles; schema v5, D-42 to D-48) followed as an owner-approved pre-trial addition (verification: task audit `docs/tasks/2026-12-06-lists-checklists/`). A second owner-approved pre-trial change (D-49 to D-58, schema v6) replaced the shortcut row with a bottom bar and a Profile menu, and added a relative week label, per-task checklists attached from Checklist templates (trips were removed), week-bounded deadlines and compact rows. It is implemented; verification: see the task audit `docs/tasks/2026-12-06-navigation-task-checklists/`. Its layout defaults (P-33) are pending owner review. A third owner-requested change, the task flows (D-59 to D-69, schema v8, designed in the [interactive prototype](docs/task-flow-prototype.html)), is implemented: the bar is Inbox, Weekly and Profile with a Profile page, the date range opens a week picker on every week with locale ranges, a row tap opens task details, the editor has a collapsed More section and inline subtasks (templates on create only), typing is saved as a recoverable draft, and repeats can be Daily, Once per week or Choose days with no deadline. Recorded so far (task audit `docs/tasks/2026-12-07-task-flows/`): host tests, the device acceptance classes on emulator-5554 (Android 16) and an en-US walk on an Android 16 emulator. The final device pass (task audit `evidence/005-final-device-pass.md`) also covered Android 8.0 (API 26) in en-GB, a device upgrade from an installed v6 build, the 360 dp, 200% text header recheck, the template sheet, a reminder tap and Inbox creation. Not yet run: API 32, en-GB on Android 16, the Saturday relocation on a device, landscape with the keyboard open and spoken TalkBack (deferred by the owner). Follow-up F001 (task dates in the device locale, recurrence pills, explicit reminders on a changed schedule, drafts while the checklist loads) was checked on a Pixel_8 emulator (API 36) in en-US, en-GB and bg-BG, light, dark and 360 dp at 200% text; API 26 and 32 were not run for it. A fourth change, the planner, picker and subtask shortcuts (D-70 to D-73, schema v9, from the approved prototype), is implemented: week, month and subtask swipes, a Dayflow date calendar in place of the Material3 date picker, and removable editor subtasks with Undo kept in the draft, with a gesture guard for edge-zone and second-finger drags (D-74) (verification is recorded in the task audit `docs/tasks/2026-12-08-planner-shortcuts/`; spoken TalkBack is outstanding). Its layout defaults (P-34) are pending owner review. The planner's refined flows were exercised on an Android 16 emulator on 2026-12-03, and the deletion and swipe flows on 2026-12-04, but a full acceptance-criteria walkthrough and screen-reader checks are still pending. There is no backend. The specifications describe intended behavior, not shipped functionality. The approved Damson/Iris redesign and bottom editor actions in [the design guide](docs/DESIGN.md) are implemented and were checked on an emulator. Retry and editor validation at 200% text in landscape with Gboard (for Category, Gboard closes when focus moves to the read-only field; see P-16) were also checked on the emulator with the [device acceptance harness](#device-acceptance-harness), and the production app was checked by hand to stay left-to-right under an Arabic locale and Force RTL. A spoken TalkBack walkthrough is still outstanding (owner, manual).

## First release

- Browse weeks, opening on the current week.
- Create, edit and delete tasks with a title, category and optional notes.
- Use six fixed categories: Work Tasks, Personal Development, Events, Shopping, Random and Fitness.
- Complete and reopen tasks within their assigned week.
- Keep data locally across app restarts, without an account or connection.

Day-specific tasks can use title prefixes such as `[Mon]`. v1 has no separate day, label or scheduling feature.

## Documentation

| Document | Purpose |
| --- | --- |
| [Product specification](docs/PRODUCT_SPEC.md) | Product goal, boundaries and confirmed requirements |
| [v1 specification](docs/V1_SPEC.md) | Screen behavior, validation and acceptance criteria |
| [Android design and UX](docs/DESIGN.md) | Design reference, approved flows, implementation baseline and design acceptance; task-flow status and outstanding checks in the task audit |
| [Interactive prototype](docs/task-flow-prototype.html) | The design source for Android flows, copy and states; open it in a browser (D-59) |
| [Roadmap](docs/ROADMAP.md) | Priorities and version allocation |
| [Architecture](docs/ARCHITECTURE.md) | Mobile foundation and later connected architecture |
| [Data model](docs/DATA_MODEL.md) | Implemented local schema v9 and storage rules |
| [Implementation plan](docs/IMPLEMENTATION_PLAN.md) | Small delivery steps and verification |
| [Decision log](docs/DECISIONS.md) | Confirmed choices and proposed defaults |
| [Agent guidance](AGENTS.md) | Scope and development conventions |
| [Claude workflow](docs/CLAUDE_WORKFLOW.md) | Fresh tasks, agents, audit records, checks and PR delivery |
| [Workflow platform roadmap](docs/WORKFLOW_PLATFORM_ROADMAP.md) | Ordered plan for validation, generalization, packaging and central PostgreSQL audit logging |
| [Workflow configuration contract](docs/WORKFLOW_CONFIG_CONTRACT.md) | Configuration format, schema, examples and validation cases (Kordrun keeps the canonical contract); Dayflow's active file is the root `kordrun.config.json` |
| [Workflow execution](docs/WORKFLOW_EXECUTION.md) | Agent reuse, parallel work, compact handoffs and complete history |
| [Task recording and verification reuse](docs/WORKFLOW_AUDIT_RECORDS.md) | Timestamped records, generated status and content-delta evidence |
| [Agent execution audit](docs/AGENT_AUDIT.md) | Agent calls, models, effort, duration and token analysis |
| [Workflow source review](docs/WORKFLOW_SOURCES.md) | Existing skills reviewed and adapted from the other repositories |
| [Pull request CI](docs/CI.md) | Required Android and workflow tooling checks before merge |

## Technology direction

Kotlin Multiplatform and Compose Multiplatform, initially targeting Android. Later releases introduce a TypeScript/NestJS backend, PostgreSQL, MCP integration and a React web client. The user-level Kordrun Claude plugin, configured by `kordrun.config.json`, coordinates development (repository-local agents and skills remain for in-flight historical tasks); the app has no dependency on Claude, Kordrun or the earlier Worca experiment.

iOS support is a future delivery target, not a current compatibility claim.

## Development workflow

Shared workflow development now continues in [Kordrun](https://github.com/mmihaylov94/kordrun). New full tasks use its user-level plugin: `/kordrun:task` plans, clarifies, critiques, implements, tests, reviews and updates docs; `/kordrun:bug` first confirms reproduction and root cause, preferably with a failing regression, then plans a focused fix. The plugin reads the root [`kordrun.config.json`](kordrun.config.json) for Dayflow's commands, branch policy, checks, docs and agent profiles. The repository-local `/dayflow-task`, `/dayflow-bug` and `start-task.mjs` remain only to finish in-flight historical tasks. The project's Claude settings install no hooks; lifecycle capture comes from the Kordrun plugin hook after a session is bound to its task. The background token collector is unchanged. See the [Claude workflows](docs/CLAUDE_WORKFLOW.md) for installation and the required Kordrun version, and the [roadmap](docs/WORKFLOW_PLATFORM_ROADMAP.md).

Fresh tasks run in the VS Code extension or terminal. Agents use role-specific models and effort, and every task has a readable audit under `docs/tasks/`. Node.js 22+ is required only for this development tooling, not the Android build.

Within a task, role agents resume with compact handoffs. Independent implementation/test preparation
and stable checks/review/doc drafting can overlap under explicit ownership; the full history remains
in the task audit. See the [execution protocol](docs/WORKFLOW_EXECUTION.md).

The [agent audit](docs/AGENT_AUDIT.md) records execution metadata and observed tokens without dollar or credit estimates. Enable token capture (Windows background collector or manual receiver) before starting Claude. Use `/dayflow-audit --all` for local sessions or `--saved` to analyze saved task snapshots pulled from another machine; reports show their coverage limits.

## Pull request checks

The [Dayflow CI workflow](docs/CI.md) defines an **Android checks** job for PRs targeting `main`,
including drafts and subsequent pushes. It checks the source branch's exact commit, runs the full
Gradle build (host tests, shared-source checks, lint and APK assembly), checks exported Room schemas,
and retains diagnostic reports for seven days. It does not run device UI tests; `build` compiles the device-test APK but does not run it. Workflow tooling CI
also runs Node tests and validation on Linux and Windows. All three checks are required by the active
`main` ruleset. Description edits and readiness changes do not rerun CI; every new source commit does.

## Mobile app setup

Verified on 2026-12-02 on Windows 11, with Android Studio Rabbit 2 (2026.2.2) and a Pixel 8 emulator running Android 16 (API 36, x86_64). The command-line build, install and launch have been verified. Android Studio's log shows it synced the project successfully, but running the app from Studio has not been checked.

### Prerequisites

- **Android SDK** with `ANDROID_HOME` set, or an `sdk.dir` entry in `apps/mobile/local.properties`. Android Studio creates that file when it opens the project.
- **Android SDK Platform 37.1** for compiling. If the SDK licenses are accepted, the first build installs it automatically. Build Tools 36.0.0 is also required; it is the AGP 9.4 default.
- **A device or emulator** running Android 8.0 (API 26) or newer.
- **Any JDK 17–27** to start the Gradle wrapper. This is usually `JAVA_HOME`; Android Studio's bundled JBR works.

You don't need to install JDK 21 separately. The build itself always runs on JDK 21, as pinned in `gradle/gradle-daemon-jvm.properties`. Gradle uses an installed JDK 21 or downloads one through the foojay resolver.

### Build, install and launch

Run these from `apps/mobile`. PowerShell is shown; in Git Bash, use `./gradlew`.

```powershell
.\gradlew.bat :androidApp:assembleDebug     # APK: androidApp/build/outputs/apk/debug/androidApp-debug.apk
.\gradlew.bat :androidApp:installDebug      # installs on the connected device or emulator
adb shell am start -n app.dayflow/.MainActivity
.\gradlew.bat build                         # lint, release assemble, shared-code check, host tests, device-test APK compile
.\gradlew.bat :composeApp:checkSharedSources  # shared-code check on its own
```

`./gradlew :composeApp:testAndroidHostTest` runs the shared `commonTest` tests and the Robolectric database tests on the JVM host; results are written to `composeApp/build/test-results/testAndroidHostTest/`. See [Running the database tests](#running-the-database-tests). `build`, which runs this command, was last verified on 2026-12-06 on Windows 11 with the JDK 21 daemon toolchain (958 host tests across 63 suites, 0 failures, 0 skipped, `docs/tasks/2026-12-06-trial-readiness/follow-ups/F001/evidence/002-host-check.md`; lint 0 errors with 3 warnings: OldTargetApi, and VectorPath and VectorRaster on the supplied splash mark; verified on the trial-readiness snapshot, together with `assembleAndroidDeviceTest`).

If more than one device is connected, add `-s <serial>` to `adb`. For Gradle, set the `ANDROID_SERIAL` environment variable.

### Android Studio

Open `apps/mobile`, not the repository root, and run the `androidApp` configuration. Android Studio Panda and later read the daemon JVM criteria file. The Gradle JDK setting (Settings > Build, Execution, Deployment > Build Tools > Gradle) should show the daemon toolchain, so the IDE and the terminal use the same JDK 21.

### JDK alignment

- **Launcher JVM.** `JAVA_HOME` starts the wrapper. On the verification machine this is Android Studio's JBR 25.0.4.1, which Gradle 9.8 supports.
- **Daemon JVM.** The build runs on JDK 21 from the criteria file, which takes precedence over `JAVA_HOME`. On the verification machine this was Temurin 21.0.7.
- **Checking it.** `.\gradlew.bat --version` reports `Daemon JVM: Compatible with Java 21`. `.\gradlew.bat -q javaToolchains` marks the JDK in use as `Current JVM`.
- **Why 21.** It is the LTS that Android Studio's own project template pins. AGP 9.4 also has a JDK 25 build warning that was fixed only in AGP 9.5.
- **Changing it.** Run `.\gradlew.bat updateDaemonJvm --jvm-version=<N>`.
- **Bytecode.** Kotlin and Java output targets JVM 11 regardless of the build JDK.

### Pinned versions

Versions are pinned in `gradle/libs.versions.toml`, plus the wrapper, which carries a distribution checksum.

| Component | Version | Compatibility constraint |
| --- | --- | --- |
| Gradle | 9.8.1 | Highest Gradle that Kotlin 2.5.0 fully supports; AGP 9.4 requires at least 9.6.0 |
| Android Gradle Plugin | 9.4.1 | Highest AGP that Kotlin 2.5.0 fully supports; Android Studio 2026.2.2 supports up to 9.5; Compose 1.13 requires at least 9.1.0 |
| Kotlin (+ Compose compiler plugin) | 2.5.0 | Latest stable |
| Compose Multiplatform (runtime, foundation, ui, material3) | 1.13.0 | Requires compileSdk 37.1 and minSdk 24 or higher |
| androidx.activity:activity-compose | 1.13.0 | Requires compileSdk 36 or higher |
| androidx.core:core-splashscreen | 1.2.0 | Native splash from API 26 to 36 (androidApp only); latest stable 1.x |
| foojay-resolver-convention | 1.0.0 | Provisions the daemon JDK when it is missing |
| Room (runtime, compiler, Gradle plugin) | 2.8.5 | Latest stable 2.x; needs compileSdk 34+ and AGP 8.4+. Room 3 was deferred (decision D-18) |
| KSP | 2.3.14 | Runs the Room compiler (`kspAndroid`). KSP2 is decoupled from the Kotlin version and needs Kotlin Gradle plugin 2.2.10+ |
| androidx.sqlite:sqlite-framework | 2.7.1 | Provides `AndroidSQLiteDriver` (platform SQLite, no native libraries); released with Room 2.8.5 |
| kotlinx-coroutines (core, test) | 1.9.0 | The version Compose and activity already resolve for the app; Room 2.8.5 needs 1.8.1+ |
| kotlinx-datetime | 0.8.0 | Pinned exactly; works with the standard library's `kotlin.time.Instant`/`Clock` (Kotlin 2.1.20+) |
| Robolectric (test only) | 4.18.1 | Runs the real Room/SQLite tests on the JVM host; supports SDK 24–37 |
| androidx.test:core (test only) | 1.7.0 | Provides `ApplicationProvider` for the Robolectric tests |
| androidx.test:runner (device test only) | 1.7.0 | `AndroidJUnitRunner` for the device acceptance harness |
| androidx.test.ext:junit (device test only) | 1.3.0 | JUnit4 rules and runner for the device acceptance harness |
| org.jetbrains.compose.ui:ui-test-junit4 (device test only) | 1.13.0 | Compose UI test rule for the harness; resolves to the androidx Compose UI test artifact at the app's Compose UI version |
| org.jetbrains.androidx.lifecycle:lifecycle-viewmodel-compose | 2.9.6 | JetBrains lifecycle line Compose Multiplatform 1.13.0 uses; shared ViewModel. On Android it resolves to Google `androidx.lifecycle:lifecycle-viewmodel-compose` 2.10.0, the lifecycle version the app already used |
| compileSdk / targetSdk / minSdk | 37.1 / 36 / 26 | targetSdk matches the tested Android 16 device; minSdk 26 provides `java.time`, so date libraries need no desugaring |

Gradle 9.9.x and AGP 9.5.x were newer than these versions but outside Kotlin 2.5.0's fully supported range.

### Project layout

- `composeApp`: a Kotlin Multiplatform library (`com.android.kotlin.multiplatform.library`) that contains the shared Compose UI in `src/commonMain`. Test-only device acceptance tests are in `src/androidDeviceTest`.
- `androidApp`: the Android application module. It holds `MainActivity` (splash, reminder permissions, open-task intents), `DayflowApplication`, the launcher icon and splash resources, and uses AGP 9's built-in Kotlin.
- The reminder runtime (alarms, notifications, receivers) is in `composeApp/src/androidMain/.../reminder`.
- `composeApp/schemas`: the exported Room schema JSON, committed. The build regenerates it, so a schema change shows up in `git status`.

AGP 9 doesn't allow the Kotlin Multiplatform plugin and the Android application plugin in the same module. That is why the app is split into these two modules.

### Using the planner

The app opens on the current week. Use the arrow buttons to change weeks, or tap the date range to open the week picker (a Monday-first month calendar with ISO week numbers; each row is one week). Tasks are grouped under the six category headers, each showing completed/total; tap a header to collapse or expand it. Empty categories start collapsed, and your choices last until the app restarts. To add a task, tap the plus button ("Add task") and choose a category, or tap a header's own plus button. Tap a task to open its details (notes, or subtasks you can tick), then "Edit task" to change its title, category and notes or subtasks and, under More, its week, due date, repeat and reminder; tap its checkbox to complete or reopen it. What you type in the editor is saved as a draft that comes back if the app is killed. Cancel or Back asks before discarding unsaved changes. To delete a task, tap "Delete task" under More in its editor, or swipe its row from right to left; both ask "Are you sure you want to delete?" and deleting cannot be undone. Swipe a row from left to right to complete it, or to reopen it if it is already completed. A swipe counts only when dragged past 40% of the row width. With gesture navigation, a drag that starts at the very edge of the screen may go Back instead.

The bottom bar switches between **Inbox** (tasks without a week; "Add to Inbox", "Schedule" and a collapsed Completed section) and **Weekly**. **Profile** is a page (a "Dayflow user" card) with **Lists**, **Completion history** (completed tasks, newest first; tap to open) and **Review unfinished tasks** (unfinished tasks from earlier weeks; select some and "Move N to…" a chosen week). Categories, Profile settings and Log out are disabled. In the editor, **Reminder** sets one notification per task (date, then time). On Android 13 and later Dayflow asks for notification permission once. Without exact-alarm access (the default on Android 14 and later) a notice says reminders may arrive up to an hour late, with **Allow exact timing**. In the editor, choose Notes or Subtasks; a new task can start its subtasks from a Checklist template made under Lists (the items are copied), and ticking the last subtask on the details page completes the task. A repeating task needs a week and can have no deadline: Daily, or Weekly as Once per week or on chosen days (Choose days). A Daily or Choose-days repeat created in the current week starts on the first chosen day from today on. A task with a week can only have a deadline inside that week. The app needs no network.

### Local database

Tasks are stored in a Room database. On a device it is `/data/data/app.dayflow/databases/dayflow.db`: app-private and removed on uninstall. `DayflowApplication` still creates the repository lazily, but the planner's first week observation at launch opens the database. The schema is version 9; upgrading is non-destructive, and an older APK cannot open a v9 database. The reminder scheduling record is in app-private SharedPreferences. Database files (`*.db`, `*.db-journal`, `*.db-shm`, `*.db-wal`) are ignored by Git.

### Running the database tests

```powershell
.\gradlew.bat :composeApp:testAndroidHostTest                           # common tests and Robolectric Room/SQLite tests
.\gradlew.bat :composeApp:testAndroidHostTest --tests 'app.dayflow.data.*'  # data-layer tests only
.\gradlew.bat :composeApp:testAndroidHostTest --tests 'app.dayflow.planner.*'  # planner tests only
```

- **What runs.** `testAndroidHostTest` runs the shared `commonTest` tests and the Robolectric tests in `androidHostTest`, which use a real file-backed SQLite database. The `app.dayflow.data.*` filter selects the Robolectric storage classes plus the pure `TaskMappingTest`. The `app.dayflow.planner.*` filter selects the shared planner tests (ViewModel and pure helpers, run without Robolectric) plus one Robolectric test of the ViewModel against the real repository.
- **JDK.** The Robolectric tests need a Java 21 test JVM, which the pinned daemon toolchain already provides. Lowering that pin would break them.
- **First run.** Robolectric downloads its Android 16 runtime jar (about 220 MB) from Maven Central into `~/.m2/repository` (`%USERPROFILE%\.m2` on Windows), so the first run needs network access.
- **SDK.** `composeApp/src/androidHostTest/resources/robolectric.properties` pins SDK 36.
- **Results.** They are written to `composeApp/build/test-results/testAndroidHostTest/`.
- **Limits.** Robolectric's SQLite is not the device's SQLite. Device verification of storage is still pending.

### Device acceptance harness

`composeApp/src/androidDeviceTest` holds test-only instrumented tests that run the real Dayflow UI in a test host activity (`AcceptanceHostActivity`) with `FakeTaskOperations` failure controls. Nothing from it is in the app's APKs (checked on the debug APK). `build` compiles the test APK (`assembleAndroidDeviceTest`) but does not run it, and CI does not run it either. Run it manually on an emulator. The test APK also contains the shared `commonTest` tests, so always filter by class rather than using `connectedAndroidDeviceTest`.

```powershell
.\gradlew.bat :composeApp:assembleAndroidDeviceTest
adb -s <serial> install -r -t composeApp\build\outputs\apk\androidTest\composeApp-androidTest.apk
adb -s <serial> shell am instrument -w -r -e class app.dayflow.acceptance.<Class> app.dayflow.composeapp.test/androidx.test.runner.AndroidJUnitRunner
adb -s <serial> uninstall app.dayflow.composeapp.test
```

- **Classes.** `RetryAcceptanceTest` (load, save on create and edit, delete from the editor and the list, completion; run at font scale 1.0 in portrait), `EditorValidationAcceptanceTest` (Notes with 10,001 characters and a scripted Category rejection), `HeaderSemanticsAcceptanceTest` (the compact header's semantics and the week picker), `DateCalendarAcceptanceTest` (replaces `MondayFirstDatePickerAcceptanceTest`: the Dayflow date calendar is Monday-first, bounded to the task's week, and has "Use date" and "Next"), `NavigationSemanticsAcceptanceTest` (the Profile tab and page, with Categories, Profile settings and Log out disabled, and Review enabled when empty), `CompactRowAcceptanceTest` (the trailing weekday on a long title at 200% text) `HarnessSmokeTest` and, for the task flows, `PlannerShortcutsAcceptanceTest` (week, month and subtask swipes, the Weekly tab, subtask removal and Undo), `SubtaskImeAcceptanceTest`, `WeekdayChipSemanticsAcceptanceTest`, `TaskDetailSemanticsAcceptanceTest`, `EditorFocusAcceptanceTest`, `ProfileSemanticsAcceptanceTest`, `RepeatPillsAcceptanceTest` and `WeekPickerSemanticsAcceptanceTest`.
- **Preconditions for `EditorValidationAcceptanceTest`.** Font scale 2.0, landscape and Gboard as the default keyboard (`adb shell settings put system font_scale 2.0`, `settings put system accelerometer_rotation 0`, `settings put system user_rotation 1`, `ime set com.google.android.inputmethod.latin/com.android.inputmethod.latin.LatinIME`). The test asserts this setup first and fails if it does not hold. Restore the settings afterwards.
- **Screenshots.** Saved on the device in `/sdcard/Download/dayflow-acceptance/`; pull them with `adb pull`.
- **Verified.** On 2026-12-05 on a Pixel 8 emulator (Android 16), the six Retry tests and the two validation tests passed; `HeaderSemanticsAcceptanceTest` also passed (3 of 3) on the same emulator on 2026-12-05. `MondayFirstDatePickerAcceptanceTest` (4 tests, since replaced by `DateCalendarAcceptanceTest`) passed on API 26, 32 and 36 on 2026-12-06; CI does not run it. On 2026-12-07, after the navigation and checklist changes, `NavigationSemanticsAcceptanceTest` (6), `HeaderSemanticsAcceptanceTest` (3), `CompactRowAcceptanceTest` (4) and `MondayFirstDatePickerAcceptanceTest` (5) passed on API 26 and API 36 emulators; the other classes were not re-run. In the Category case Gboard was open when Save was tapped, but it closes when focus moves to the read-only Category field. The task-flow classes and their results are recorded in the task audit `docs/tasks/2026-12-07-task-flows/`; CI does not run them.

### Shared-code check

`checkSharedSources` scans every non-Android source set in `composeApp`, such as `commonMain` and `commonTest`. It fails the build if code there references Android SDK packages (`android.*` or `dalvik.*`), whether through an import or a fully qualified name. Every Kotlin compilation in `composeApp` depends on it, so assemble, install and Android Studio builds fail too, not only `check`.

The check is needed because, with Android as the only target, the compiler itself accepts these references in shared code. It is a guardrail with known limits:

- **What it doesn't catch.** It does not detect other platform-only APIs, such as `java.*` or Android-only `androidx` libraries. Text in string literals can also trigger it.
- **What it doesn't prove.** Passing it doesn't mean the code would compile for iOS.

Put Android code in `composeApp/src/androidMain` or in `androidApp`.

### Expected build output

- **Deprecation warning.** `Configuration.setVisible(boolean) ... deprecated` comes from AGP 9.4.1's internals, not from project scripts. It only becomes a problem with Gradle 11.
- **Strip message.** `Unable to strip ... libandroidx.graphics.path.so` appears because the NDK isn't installed. The library is packaged unstripped, which is harmless.
- **Lint warnings.** `OldTargetApi` reflects the intentional targetSdk 36. `VectorPath` and `VectorRaster` come from the supplied splash mark, which must not be edited. `MissingApplicationIcon` no longer appears.

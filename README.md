# Dayflow

Dayflow is a personal weekly task planner. The first release is a small, offline Android app: choose a week, organize tasks by category, and mark them complete.

**Status:** foundation stage. A minimal Android app in [apps/mobile](apps/mobile) builds, installs and shows a placeholder Dayflow screen ([implementation plan](docs/IMPLEMENTATION_PLAN.md) step 1). The shared category catalog and task-input validation now exist, with host tests. There are still no planner screens, storage or backend. The specifications describe intended behavior, not shipped functionality.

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
| [Roadmap](docs/ROADMAP.md) | Priorities and version allocation |
| [Architecture](docs/ARCHITECTURE.md) | Mobile foundation and later connected architecture |
| [Data model](docs/DATA_MODEL.md) | Proposed local entities and storage rules |
| [Implementation plan](docs/IMPLEMENTATION_PLAN.md) | Small delivery steps and verification |
| [Decision log](docs/DECISIONS.md) | Confirmed choices and proposed defaults |
| [Agent guidance](AGENTS.md) | Scope and development conventions |

## Technology direction

Kotlin Multiplatform and Compose Multiplatform, initially targeting Android. Later releases introduce a TypeScript/NestJS backend, PostgreSQL, MCP integration and a React web client. Worca is a development orchestration experiment; the app must not depend on it to run.

iOS support is a future delivery target, not a current compatibility claim.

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
.\gradlew.bat build                         # lint, release assemble, shared-code check and host tests
.\gradlew.bat :composeApp:checkSharedSources  # shared-code check on its own
```

`./gradlew :composeApp:testAndroidHostTest` runs the shared `commonTest` tests on the JVM host; results are written to `composeApp/build/test-results/testAndroidHostTest/`. This command was verified on 2026-12-02 on Linux Mint 21.3 with OpenJDK 21.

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
| foojay-resolver-convention | 1.0.0 | Provisions the daemon JDK when it is missing |
| compileSdk / targetSdk / minSdk | 37.1 / 36 / 26 | targetSdk matches the tested Android 16 device; minSdk 26 provides `java.time`, so date libraries need no desugaring |

Gradle 9.9.x and AGP 9.5.x were newer than these versions but outside Kotlin 2.5.0's fully supported range.

### Project layout

- `composeApp`: a Kotlin Multiplatform library (`com.android.kotlin.multiplatform.library`) that contains the shared Compose UI in `src/commonMain`.
- `androidApp`: the Android application module. It holds `MainActivity` and uses AGP 9's built-in Kotlin.

AGP 9 doesn't allow the Kotlin Multiplatform plugin and the Android application plugin in the same module. That is why the app is split into these two modules.

### Shared-code check

`checkSharedSources` scans every non-Android source set in `composeApp`, such as `commonMain` and `commonTest`. It fails the build if code there references Android SDK packages (`android.*` or `dalvik.*`), whether through an import or a fully qualified name. Every Kotlin compilation in `composeApp` depends on it, so assemble, install and Android Studio builds fail too, not only `check`.

The check is needed because, with Android as the only target, the compiler itself accepts these references in shared code. It is a guardrail with known limits:

- **What it doesn't catch.** It does not detect other platform-only APIs, such as `java.*` or Android-only `androidx` libraries. Text in string literals can also trigger it.
- **What it doesn't prove.** Passing it doesn't mean the code would compile for iOS.

Put Android code in `composeApp/src/androidMain` or in `androidApp`.

### Expected build output

- **Deprecation warning.** `Configuration.setVisible(boolean) ... deprecated` comes from AGP 9.4.1's internals, not from project scripts. It only becomes a problem with Gradle 11.
- **Strip message.** `Unable to strip ... libandroidx.graphics.path.so` appears because the NDK isn't installed. The library is packaged unstripped, which is harmless.
- **Lint warnings.** `OldTargetApi` reflects the intentional targetSdk 36. `MissingApplicationIcon` appears because there is no app icon yet.

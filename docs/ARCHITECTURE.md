# Architecture

Status: proposed implementation architecture following the agreed technology direction. The Android build foundation exists: a placeholder screen, plus the shared category catalog and task-input validation. There is no repository, storage or planner screen yet. The verified toolchain versions are listed in the README.

## v1

Android is the only initial delivery target. Use Kotlin Multiplatform for shared mobile logic and Compose Multiplatform for UI. Keep Android-specific behavior outside shared code.

```text
Weekly screen / Task editor (Compose)
                 |
        Screen state and actions
                 |
    Shared validation and task operations
                 |
          Task repository
                 |
       Local Room / SQLite store
```

The repository isolates persistence from the UI. Screen code observes task state and submits actions; it does not query database tables directly. Keep separate storage entities and application models where their responsibilities differ. Add use-case classes only when they clarify logic; do not create empty abstraction layers.

Room Multiplatform is the proposed local store. Kotlin coroutines and StateFlow are proposed for asynchronous operations and observable screen state. Kotlin date/time utilities provide calendar calculations through a controllable clock. Exact dependency versions, platform requirements and compatibility must be verified during scaffolding.

There is no network data source, server, account, sync queue or MCP service in v1. Database operations must be atomic, and schema upgrades must preserve data rather than silently recreate the database.

## Source layout

AGP 9 does not allow the Kotlin Multiplatform plugin and the Android application plugin in the same module. The Android entry point therefore lives in its own module. Of the paths below, only `commonMain` and `commonTest` in `composeApp` and `src/main` in `androidApp` exist so far. Create the other paths as implementation needs them.

```text
apps/mobile/
  composeApp/      # KMP library (com.android.kotlin.multiplatform.library)
    src/
      commonMain/  # Shared UI, models, validation, repositories
      commonTest/  # Shared behavior tests (compiled as Android host tests)
      androidMain/ # Android implementations of shared expectations, e.g. database setup
  androidApp/      # Android application: MainActivity, manifest, app resources
    src/main/
docs/
```

Add iOS source sets and an iOS host when they can be built and tested. Keep Android SDK imports out of shared code now. With Android as the only target, the compiler does not reject `android.*` references in `commonMain`. The `checkSharedSources` build task fills that gap: it fails `composeApp` compilation when a non-Android source set references `android.*` or `dalvik.*`. It does not catch other platform-only APIs, such as `java.*` or Android-only `androidx` libraries, so review still applies. A shared architecture alone is not proof of iOS compatibility.

## Later connected architecture

```text
Android local store <--> Sync / REST API <--> NestJS services <--> PostgreSQL
React web client ----------> REST API -----------^
AI clients ----------------> MCP tools ----------^
```

Use a modular NestJS backend rather than microservices. REST and MCP operations must use the same application rules and authorization. PostgreSQL holds server-side data; mobile retains local storage for offline operation.

Before v4 implementation, specify account ownership, initial data migration, change tracking, retries, deletion propagation, idempotency and conflict resolution. Local UUIDs and timestamps help prepare for this work but do not constitute a sync protocol.

Add `apps/backend`, `apps/web`, `apps/mcp` and shared TypeScript API contracts when their releases begin. React remains the web direction. Do not implement speculative APIs or duplicate Kotlin models in TypeScript during v1.

## Worca

Worca is an optional development orchestration experiment. Begin with a bounded task and inspect its changes and validation results. Its supported integration mechanism has not been verified here. Dayflow must build and run independently of Worca, and no Worca SDK or runtime belongs in the v1 app.

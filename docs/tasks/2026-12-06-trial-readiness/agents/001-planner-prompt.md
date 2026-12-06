Assignment: D001, dayflow-planner, logical worker W-planner, new, phase draft.

Goal and done condition: draft one bounded, testable plan that completes milestone v1.1 (D-32) in a single PR: (1) Inbox, (2) unfinished-task review/rescheduling, (3) completion history, (4) one optional local reminder per task, (5) approved launcher icon (adaptive + themed) and native splash screen. The owner's exact request is prompts/001.md in this task directory: read it in full; every sentence there is binding (journeys, data preservation, recurrence/time-zone rules, worked example, device evidence on min and modern Android, TalkBack deferred, docs to update).

State: branch feat/2026-12-06-trial-readiness at 0185fac (origin/main), clean except this task folder and the four untracked approved assets in docs/branding/ (they ship in the PR). WRITING has not started.

Decisions: the owner direction in prompts/001.md supersedes AGENTS.md "follow-ups not started" and the "not in v1.1" lists. Existing confirmed decisions D-01..D-36 and approved P-21 (a)-(c) still bind (weekly planner is home, FAB category-first fast path D-27, due-today inline D-35, recurrence D-36/P-18/P-22, non-destructive Room migrations P-17, shared code free of android.* with Android code in androidApp/androidMain, persistence behind TaskOperations/TaskRepository D-26). Follow the Iris/I2 design (docs/DESIGN.md). No networking, accounts or Today screen.

Read: prompts/001.md; AGENTS.md; docs/PRODUCT_SPEC.md, V1_SPEC.md (Milestone 1.1), DATA_MODEL.md, DECISIONS.md, DESIGN.md, ROADMAP.md, ARCHITECTURE.md, IMPLEMENTATION_PLAN.md (verification) and README.md (build/device commands). Source: apps/mobile/composeApp/src/commonMain/kotlin/app/dayflow/{data,planner,task}/, androidMain, androidApp (MainActivity, manifest, themes), schemas/1.json and 2.json, existing tests and androidDeviceTest harness. Assets: docs/branding/*.svg and *.xml.

Ownership: READ ONLY. Return the plan in your report; the coordinator saves it.

Plan must contain:
- Goal, explicit exclusions, user-journey map, and an interaction matrix resolving Inbox x week x deadline x recurrence x history x reminder (e.g. can an occurrence go to Inbox; due Inbox task in the overview and counts; reminder on recurring occurrences and generated rows; reminder vs. completion/reopen/delete/move; history after reopen/re-complete/delete; review exclusion/inclusion of occurrences and how a moved occurrence avoids duplicates).
- Completion history: state what existing v2 data can establish (only current completedAt) before choosing; never fabricate timestamps.
- Schema v3 design and non-destructive migration (AutoMigration vs manual; nullable week; new tables/columns; identity hash export; migration tests including an existing recurring series across upgrade).
- Reminder architecture: storage representation (local wall time vs instant) and time-zone/DST rule, scheduling API and Android permissions (POST_NOTIFICATIONS, exact-alarm choice with justification for minSdk 26/targetSdk 36), reconciliation triggers (edit, complete, reopen, delete, move, boot, time/zone change, app update, app start), notification tap routing to the right task, stale/duplicate prevention, no new network.
- Splash/icon: adaptive icon background/foreground/monochrome, whether any non-adaptive fallback is needed at minSdk 26, themed icon (API 33+), splash on API 26-30 vs 31+ (core-splashscreen or platform), mask fit analysis of the supplied geometry, no second splash or delay.
- UI: entry points from the weekly planner, screens/sheets, states, copy; mark which are design defaults for owner review.
- New acceptance criteria (continue numbering from AC-34), code map, implementation slices with disjoint file ownership (max two implementers + a test writer), settled interfaces, dependency additions with reason, and the verification route: host tests, device tests, emulator scenarios (API 26 and API 36), the owner's worked example, reminder delivery + tap, launcher mask and cold-launch evidence.
- Material questions for the owner only where the request and decisions leave a real product choice (one compact batch, each with options and your recommendation). Do not ask about routine engineering choices.

Dependencies: none; no parallel writers. Checks: NO COMMANDS.

Return: outcome, the full draft plan, numbered material questions, risks/gaps.

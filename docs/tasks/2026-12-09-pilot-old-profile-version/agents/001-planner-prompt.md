# Planner brief (D001, W-planner, DRAFT)

Task: docs/tasks/2026-12-09-pilot-old-profile-version (feature workflow, branch
feat/2026-12-09-pilot-old-profile-version, based on origin/main d6c3ae0). The exact request is in
docs/tasks/2026-12-09-pilot-old-profile-version/prompts/001.md. Read it first.

Goal: below "Log out" on the Profile tab, show a small centered caption "Version <versionName>"
(e.g. "Version 0.1.0") in the secondary text color. The value comes from the Android app's
versionName in apps/mobile/androidApp/build.gradle.kts (currently "0.1.0") and is passed into the
shared ProfileScreen as a parameter; shared code must not reference Android APIs. The caption text
lives in PlannerText with a host test for its formatting. The caption is not a button and is read
once by TalkBack. Update the docs that describe the Profile page.

Known starting points (verify, do not trust):
- apps/mobile/composeApp/src/commonMain/kotlin/app/dayflow/planner/ProfileScreen.kt
- apps/mobile/composeApp/src/commonMain/kotlin/app/dayflow/App.kt (calls ProfileScreen)
- apps/mobile/androidApp/build.gradle.kts (versionName = "0.1.0"); find how androidApp hosts App
  (MainActivity or similar) and how other host values (e.g. WeekRangeFormat) reach App.
- PlannerText (find it) and its existing commonTest tests.
- Project guidance: AGENTS.md (Architecture section), docs/DESIGN.md (Profile page sections and the
  "Current design reference"), docs/task-flow-prototype.html (Profile phone canvas), docs/V1_SPEC.md,
  docs/PRODUCT_SPEC.md, docs/DECISIONS.md, README.md, docs/ANDROID_UI_VERIFICATION.md. Read only the
  Profile-relevant parts.

Constraints:
- No one can answer questions in this session. Do not block on questions: choose reasonable defaults
  and list each one under "Defaults chosen" with its reason, so the coordinator can record them.
  Still list any question you would have asked, with the default you chose.
- Decide how the version string reaches the Android host (e.g. BuildConfig.VERSION_NAME with
  buildConfig enabled, PackageManager at runtime, or a generated constant) and justify the choice
  against build/CI impact (gradle-config verification rule triggers a full `build` if Gradle changes).
- Decide whether a decision entry (docs/DECISIONS.md, next D-number) and prototype update are
  warranted (AGENTS.md says design changes are made in the prototype first; D-59).
- Decide the TalkBack semantics (plain Text is read once; ensure no click/role semantics and no
  duplicate content description).

Return: goal, exclusions, numbered acceptance criteria, code map (files and the change in each),
ownership split for one implementer (production code + docs?) and one test writer (test files),
the settled interface (ProfileScreen and PlannerText signatures), verification route (which config
rules: shared-kotlin, shared-ui, gradle-config, prose; and android-ui manual acceptance on
emulator-5554 with screenshots), docs to update, risks, and "Defaults chosen". READ ONLY: do not edit.

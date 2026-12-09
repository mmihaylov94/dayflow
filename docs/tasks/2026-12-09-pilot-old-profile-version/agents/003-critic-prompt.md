# Plan critic brief (D003, W-critic)

Task: docs/tasks/2026-12-09-pilot-old-profile-version (repo root C:/Users/mmiha/Programming/dfp-old).
Request: prompts/001.md. Finalized plan: plans/001-plan.md, which points to agents/002-planner-result.md.
Defaults (no user answers available): questions/001-clarification.md.

Critique the plan once, independently, against the request and the actual code. Focus on:
- Whether `buildFeatures { buildConfig = true }` is valid in this AGP version
  (gradle/libs.versions.toml, apps/mobile/androidApp/build.gradle.kts) and any simpler/safer
  route for getting versionName into MainActivity.
- Whether a required `versionName` on `App`/`ProfileScreen` breaks other callers (grep all
  `App(` / `ProfileScreen(` / `PlannerRoot(` call sites, including device tests and previews).
- Profile layout: Log out is bottom-pinned via a weight Spacer; does adding the caption keep
  existing ProfileSemanticsAcceptanceTest assertions true and the caption reachable at 200% text?
- TalkBack "read once": is a plain Text inside the existing scrolling Column truly its own single
  node (no merging ancestor)?
- Docs list completeness for "the docs that describe the Profile page" (grep for Profile/Log out
  in README.md and docs/), and the decision number (D-75) and AC-TF11 amendment.
- The verification route versus kordrun.config.json rules and docs/ANDROID_UI_VERIFICATION.md.

Return prioritized findings (blocker / major / minor), each with evidence (file:line) and a
concrete correction. Do not repeat the whole investigation. READ ONLY.

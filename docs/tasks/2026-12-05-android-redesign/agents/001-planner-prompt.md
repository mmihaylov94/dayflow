Assignment: D001, dayflow-planner, W-planner, new, draft

Goal and done condition: Draft a small, testable implementation plan for the approved Dayflow Android redesign (task prompt: docs/tasks/2026-12-05-android-redesign/prompts/001.md, read it in full). The plan is done when it names every affected file/symbol, the theme/token approach, the planner and editor layout changes, the slices with disjoint file ownership (one implementer by default; two only if genuinely independent), the tests to add/update, and the scoped design and functional acceptance checks, plus any material clarification questions for the user.

State: branch feat/2026-12-05-android-redesign, base origin/main 90fa682, clean tree. No product edits yet.

Decisions (binding):
- docs/DESIGN.md is the visual source of truth: sections "Weekly planner", "Task editor", "Color, type and dimensions", "Interaction and feedback", "Adaptation and design acceptance". D-31 in docs/DECISIONS.md records the approved choices. docs/design-comparison.html is exploratory only; do not copy alternatives wholesale.
- docs/V1_SPEC.md governs behavior, especially the Weekly screen, Task editor, Accessibility sections and AC-14..AC-17.
- Preserve existing offline behavior: category-first creation (D-27), expansion/counts and save-and-reveal (D-28), validation/focus (D-29), unsaved-change prompt (D-23), delete dialog and swipe semantics (D-30). Scope is the redesign only; no new features.
- AGENTS.md architecture: shared UI in commonMain must stay free of android.*/dalvik.* (checkSharedSources); no new dependencies unless justified. P-12 notes icons are copied Material path data in PlannerIcons.kt; D-31 requests outline category icons.
- Category rows: chevron, bare outline icon, semibold name, plain completed/total count, separate trailing plus. Task rows: square checkbox, wrapping title. One continuous list surface with 24 dp rounded top corners and 1 dp inset dividers. Editor: compact Back+title top bar; pinned full-width Cancel (outlined) / Save (filled) bottom row above navigation inset or IME; scrollable form; red trash directly below Week on existing tasks only.

Read: the docs above; apps/mobile/composeApp/src/commonMain/kotlin/app/dayflow/App.kt and planner/*.kt (WeeklyPlannerScreen, TaskEditorScreen, PlannerRows, PlannerIcons, CategoryChooserSheet, DeleteConfirmationDialog, SwipeActionRow, PlannerText); androidApp MainActivity.kt (edge-to-edge/IME/theme handling); existing commonTest planner tests to know what UI tests exist; docs/IMPLEMENTATION_PLAN.md step notes for D-31.

Ownership: READ ONLY.

Dependencies: none; you are the only active worker.

Checks: NO COMMANDS. Propose the verification route: which host/UI tests to run, the full Gradle build, and the on-device dayflow-ui-review checklist (emulators Pixel_8 and Medium_Phone_API_36.1 are installed) covering DESIGN.md acceptance items 1-4 and AC-17 explicitly.

Return: outcome; the plan (goal, non-goals, design mapping table from guide region to composable, slices/ownership, interfaces that tests may rely on such as test tags or semantics, test plan, verification plan, risks); numbered material clarification questions only if a decision is genuinely missing; gaps.

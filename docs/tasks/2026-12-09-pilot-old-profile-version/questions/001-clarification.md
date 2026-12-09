# Clarification 001 — no questions asked

The prompt states: "No one can answer questions in this session; decide reasonable defaults yourself
and record them." No question was sent to the user and no answer was received. Every item below is
an agent (coordinator/planner) choice, not a user decision. Source: agents/002-planner-result.md,
"Defaults chosen".

| # | Question that would have been asked | Default adopted | Chosen by |
|---|---|---|---|
| 1 | Is a Gradle change acceptable to expose versionName? | `buildFeatures { buildConfig = true }` in androidApp; MainActivity passes `BuildConfig.VERSION_NAME` | planner, accepted by coordinator |
| 2 | Should a host without a version hide the caption? | No; `versionName: String` is required on `App` and `ProfileScreen` | planner, accepted by coordinator |
| 3 | Exact style/spacing for "small" and "secondary"? | `bodySmall`, `onSurfaceVariant` (secondaryText), 8 dp above, centered | planner, accepted by coordinator |
| 4 | Placement relative to the bottom-pinned Log out? | Directly under Log out, both pinned to the bottom by the existing weight spacer | planner, accepted by coordinator |
| 5 | Name/format of the PlannerText entry? | `PlannerText.versionLabel(versionName)` = `"Version $versionName"`, verbatim | planner, accepted by coordinator |
| 6 | Record a decision and update the prototype? | Yes: DECISIONS D-75 and prototype Profile canvas | planner, accepted by coordinator |
| 7 | New acceptance criterion or amend AC-TF11? | Amend AC-TF11 | planner, accepted by coordinator |
| 8 | Device-test version value? | `"0.0.0-test"` | planner, accepted by coordinator |
| 9 | Spoken TalkBack? | Run only if feasible; otherwise report NOT RUN with semantics/dump evidence | planner, accepted by coordinator |
| 10 | Fix stale PRODUCT_SPEC FR-18/FR-22? | No; reported as pre-existing drift | planner, accepted by coordinator |

Pilot constraints taken from the prompt (user instructions, not defaults): slug, base origin/main,
draft PR to main, wait for required CI on final head, never mark ready or merge, emulator-5554 for
UI acceptance.

# Decisions

| ID | Time (UTC) | By | Decision | Reason / evidence |
| --- | --- | --- | --- | --- |
| T-01 | 2026-12-05T11:33Z | User | Keep the task-row notes indicator, styled as secondary 14/20 text under the title. | [clarifications.md](clarifications.md) Q1. |
| T-02 | 2026-12-05T11:34Z | Coordinator | Plan 001 draft is the final plan by reference; no unchanged finalization pass. | The only question was answered with the planner's own recommendation; no facts or criteria changed. |
| T-03 | 2026-12-05T11:34Z | Coordinator | Include list clearance for a visible snackbar (DESIGN.md "Add button" row) in scope rather than deferring it, provided save-and-reveal still shows the task fully above the FAB and snackbar. Implementer reports if this cannot be done without ViewModel changes. | It is part of the approved target the user asked to implement; the planner proposed deferring it. Subject to critique. |
| T-04 | 2026-12-05T11:34Z | Planner (accepted) | Implementation choices in plan §3 "Implementation choices" (DayflowTheme with CompositionLocal header roles, named Dayflow text styles, labelPosition Above if available, dividers drawn inside items, panel insets, 640 dp content cap, BoxWithConstraints for short windows, PlannerText.BACK). | [agents/001-planner-result.md](agents/001-planner-result.md) §3. |

## Plan critique dispositions (critique 001, 2026-12-05T11:45Z, coordinator)

| Finding | Disposition | Reason / evidence |
| --- | --- | --- |
| CR-1 blocker: snackbar clearance missing (T-03) | Accept | Add measured snackbar height to list bottom padding and reveal clearance; nav-bar inset as Modifier padding; device check; drop from known limits. |
| CR-2 major: editor lacks 640 dp cap | Accept | DESIGN.md "Adaptation" requires the editor form and footer to follow the content width. Header controls row also capped at 640 dp so arrows do not sit at the window edges. |
| CR-3 major: unmapped M3 roles | Accept | Map inverseSurface/inverseOnSurface/inversePrimary, errorContainer/onErrorContainer and surfaceVariant explicitly; test contrast. |
| CR-4 major: Retry not exercised on device | Accept | Record as outstanding device acceptance (no fault-injection hook is added in this redesign task); PR stays draft unless the user waives it. |
| CR-5 minor: invisible panel corners | Accept | Header-colored container/backdrop behind the panel. |
| CR-6 minor: divider placement vs swipe | Accept | Divider is a sibling below SwipeActionRow within the same lazy item. |
| CR-7 minor: labelPosition fallback limits | Accept | No TextFieldState migration; fallback recorded as unmet DESIGN item; apply to category field too. |
| CR-8 minor: AC-17 step order and inset checks | Accept | Reordered device steps, inset screenshots, one 3-button-navigation pass. |
| CR-9 optional: parallel test writer | Accept (modified) | Serialize: implementer first; test writer then writes DayflowThemeTest and PlannerTextTest from DESIGN.md independently of the implementer's transcription, against the integrated code. |
| CR-10 optional: reduced motion | Accept | No new animations; existing motion unchanged. |
| Gap: system Back during save | Note, no change | Current code keeps BackHandler enabled and disables the toolbar Cancel while saving (TaskEditorScreen.kt:99,133). Preserve this existing behavior for the new toolbar Back and bottom Cancel; reviewer verifies. |

## Implementation follow-ups (2026-12-05T12:15Z)

| ID | By | Decision | Reason / evidence |
| --- | --- | --- | --- |
| T-05 | User | Personal Development uses the classic Material Icons outlined `eco` leaf, copied verbatim from google/material-design-icons `src/action/eco/materialiconsoutlined/24px.svg` at 10ecc147 (Apache 2.0); P-12 note records the second source. | clarifications.md Q2. |
| T-06 | User | Editor Title, Category and Notes get a visible text label above the outlined field (4 dp gap), with the field keeping the same accessible name; no TextFieldState migration. Supersedes the CR-7 fallback. | clarifications.md Q3. |
| T-07 | Coordinator | `work_outline` (hollow briefcase) accepted in place of outlined `work`. | Implementer deviation 2: the outlined `work` asset is identical to the filled one. |
| T-08 | Coordinator | Implementer-chosen spacing values (deviation 4) accepted pending visual review. | Not specified by DESIGN.md; review on device. |

## Review and device dispositions (2026-12-05T12:50Z, coordinator)

Sources: [agents/009-reviewer-result.md](agents/009-reviewer-result.md) and [evidence/002-ui-review.md](evidence/002-ui-review.md).

| Finding | Disposition | Reason / evidence |
| --- | --- | --- |
| R-1 minor: planner list inset includes the IME | Accept, repair round 1 | Cheap fix. Restores the pre-change inset reference shared with the FAB and snackbar. |
| R-2 minor: editor does not adapt to short windows | Accept, repair round 1 (see T-09) | Confirmed on the device: short landscape with the keyboard open leaves a form viewport of about 4 px (screens 62, 63). |
| R-3 optional: three text roles tested only at 3:1 | Accept, repair round 1 (tests) | DESIGN.md requires 4.5:1 for normal text. Current values pass. |
| R-4 nit: stale comments | Accept | Trivial. |
| R-5 nit: editor title heading semantics | Accept | Helps TalkBack heading navigation at negligible cost. |
| R-6 nit: ArrowBack autoMirror not asserted | Accept (tests) | One line. |

| ID | By | Decision | Reason / evidence |
| --- | --- | --- | --- |
| T-09 | Coordinator | In a short editor window with the keyboard open, the compact top bar (Back and title) scrolls away with the form, while Cancel and Save stay pinned above the keyboard. The action row's vertical padding also drops to 4 dp. In every other window state the top bar stays pinned as designed. A plum status-bar strip remains. The implementer chooses the exact threshold from measured budgets so the Title label, field and error fit. | Explicit request: Cancel and Save are pinned and stay reachable above the keyboard. DESIGN.md "Adaptation" says decorative space shrinks before the focused field loses space. Reducing padding alone cannot fit a field in about 148 dp: keyboard about 263 dp out of 411 dp, status bar about 29 dp. Toolbar Back stays reachable by scrolling up, and system Back is unchanged. The user can revisit this at PR review. |
| T-10 | Coordinator (2026-12-05T13:10Z) | Accept the residual limit from [agents/011-implementer-result.md](agents/011-implementer-result.md). On a 411 dp-tall phone in landscape with a docked keyboard, the short mode leaves about 63 dp of form. The focused field is visible, and its label and error are reachable by scrolling, but the whole group does not fit at once. Pinned Cancel/Save and the status-bar strip are kept. Recorded as a known limit in the docs and the PR. | Fitting the group would mean dropping the pinned actions, which the user explicitly asked for. The defect that blocked use (a 4 px form) is fixed. Subject to the device re-check and the reviewer's verdict; the user can revisit this at PR review. |
| R1-D1 | Coordinator (2026-12-05T13:25Z) | Device finding on `9b9de11f`: in short mode the validation error is cut in half, about 6 dp short (evidence 002, screen 66). Repair round 2, the last one: in short mode only, drop the action row's vertical padding to 0, which keeps the 48 dp buttons. Have bring-into-view show the field and its supporting or error text rather than the label. This amends T-10: the label may scroll out of view, but the field and its error must be visible. | DESIGN.md "Adaptation" lets decorative space shrink before the focused field loses space, and the error is the validation feedback AC-17 checks. |
| R2-1 | Coordinator (2026-12-05T13:30Z) | D014 finding 1 (threshold ignores font size): accept into repair round 2. Scale the threshold by `fontScale` (at least 1). | Cheap, same file, same round. Prevents the R-2 problem returning at 200% in split screen or on tablets. |
| R2-2 | Coordinator | D014 finding 2 (wording): accept. The docs and PR describe short mode as "less than the threshold between the status bar and the keyboard or navigation bar". | Matches the code. |
| R2-3 | Coordinator | D014 finding 3 (3-button navigation, landscape short mode: plum stops at the side navigation bar): accept as cosmetic and unchanged. | Rare state, no function lost. |
| R2-4 | Coordinator | D014 finding 4 (optional pure-helper test): defer. | Low value, per the reviewer and test writer. |
| R3-1 | Coordinator (2026-12-05T13:05Z UTC) | D017 docs findings: apply 1 (must-fix, the reviewer's exact wording or an equivalent), 3 (README build record: 2026-12-05, 326 host tests), 4 (ARCHITECTURE theme package and status-bar note), 5 (P-16 decision entry for the short-window editor) and 6 (status-line nits). Finding 2 is resolved by evidence rather than a qualifier: split screen in both panes was re-checked on `be8c7fc5` (evidence 002, screens 73–76). Naming nit `showLabelOnFocus`: declined, because it would be a product change that invalidates the build, and the comment already explains it. | Prose-only changes keep the D016 build and the round-2 device evidence, provided the manifest shows only docs changed. |
| R4-1 | Coordinator (2026-12-05T13:20Z UTC) | D019 optional date-stamp nits (DECISIONS.md:3, IMPLEMENTATION_PLAN.md:39): declined for this PR. The emulator `hw.keyboard` setting was already restored from backup (`config.ini` matches the backup) and the emulator restarted. | Cosmetic. Avoids another docs snapshot after the gate closed. |

## Prompt 002: 200% validation error (2026-12-05, coordinator)

| ID | By | Decision | Reason / evidence |
| --- | --- | --- | --- |
| P2-0 | Coordinator | Prompt 002 is a new user-authorized stage for this task, not a third automatic repair round. Prior-session agent handles are not resumable, so the workers are replacements with the same logical IDs. | prompts/002.md. ListAgents in session ed21d8c1 shows no prior subagents. |
| P2-1 | Coordinator | Plan 003 draft is final by reference; no clarification needed. | [plans/003-final-ref.md](plans/003-final-ref.md), clarifications.md "Prompt 002". |
| P2-2 | Coordinator | D021 finding 1: accept. Device acceptance records the visible field height in px and whether the text line and cursor are visible. P-16 and this entry use measured figures, not the plan's "about 30 dp". | Critic's arithmetic: the field alone is taller than the 69 dp viewport. |
| P2-3 | Coordinator | D021 finding 2: accept. Amends R1-D1: when the field plus its error is taller than the form viewport, the complete error takes priority and the top of the field may scroll out of view. The field stays focused and partly visible. Short mode still excludes the label from the scroll area. | Prompt 002 requires the complete error to be visible immediately. Pinned actions stay (T-09). |
| P2-4 | Coordinator | D021 finding 3: accept. Save with the keyboard closed (6F/6G) at 200% is acceptance, not a limit, because prompt 002's requirement is general. 6F/6G at default size is added as a regression check. Pre-approved fallback: if the keyboard-closed path fails on the device, the same implementer waits for the IME animation to finish before the error scroll. No other scope change. | Keeps the smallest fix first and settles scope before the device check. |
| P2-5 | Coordinator | D021 finding 4: accept. Delivery (push to PR #17, three required CI jobs on the new head, no merge) is covered by the workflow's deliver stage. | prompts/002.md. |
| P2-6 | Coordinator | D021 finding 5: accept. Do not attach the error requester to the Notes counter `Text`. KDoc describes the outcome (the error is shown even if the field's top scrolls out) without claiming an edge-alignment rule. Category and Notes paths are verified in code only. | Unreachable code; accurate docs. |
| P2-7 | Coordinator | Plan 003 plus P2-2 to P2-6 is the implementation plan. No planner revision was dispatched: the amendments are bounded choices and verification additions, not a design change. The test writer is serialized into the verification wave because the change has no unit-testable surface (Compose scroll only; no UI-test dependency, by earlier decision). It assesses whether any test is warranted. | WORKFLOW_EXECUTION.md: bounded choices in decisions.md; a reason is recorded for serializing. |
| P2-8 | User (Q4, 2026-12-05T14:22Z) | Supersedes P2-4. Keep only the D022 two-step scroll and remove the D023 keyboard-settle wait. Save with the keyboard closed at 200%, when the keyboard opens afterwards, is a verified known limit (P-16 and PR). | D023 device check: Gboard appeared about 1.2–1.9 s after Save, after the 500 ms timeout, so the error ended behind the row (`.dayflow/p002-evidence/6G-new-font200-transition.mp4`, frames). clarifications.md Q4. |
| P2-9 | Coordinator (2026-12-05T14:46Z) | D026 finding 1 (must-fix, wording): accept. Evidence rows for default landscape are corrected: the error is fully visible and about 2 dp of the field's top outline sits under the status-bar strip (before the change, 6 px of the error were behind the row). The 6G default row says "as before". The docs patch drops "fully visible, unchanged" for landscape. | final-6A dump: field [468,68], viewport from 74. This is the intended P2-3 trade. |
| P2-10 | Coordinator | D026 finding 2: accept. The cursor wording becomes "the lower ~16 dp of the text line and cursor". | Measured from the field's bottom border at ~158 px. |
| P2-11 | Coordinator | D026 finding 3: accept as repair round 1 for prompt 002, comments only. KDoc qualifies the P-16 limit, says callers attach FieldTarget.error, and the effect comment says "both scrolls" and that the error scroll is skipped when the first is cancelled. Comment-only source delta: the full build is rerun. The device evidence on 10e14afe is retained because no executable code changes; the manifest comparison must show only TaskEditorScreen.kt, and the reviewer confirms comment-only. | Accuracy of shipped docs; build freshness rule. |
| P2-12 | Coordinator | D026 finding 4: accept. Rows that were inferred or observed but not captured are labelled so. The Q4 statement "it also failed before" is inferred from code: the old build ran the same single field scroll, and it failed even with the keyboard already open. It was not captured on 3fb5061; the final report says so. | Honest evidence. |
| P2-13 | Coordinator (2026-12-05T14:58Z) | D030: finding 1 (must-fix) applied with the reviewer's exact phrase. Finding 2 applied as the reviewer's exact "with the keyboard open" qualifier in DECISIONS.md, DESIGN.md and IMPLEMENTATION_PLAN.md. Findings 3 and 4 applied to evidence rows 100 and 101 (audit only). Prose-only delta d5910288 → 572975ec (evidence/009-content.json; changed paths only the three docs), so D029 and the device evidence stay valid. Sent to the reviewer to close its gate. | agents/030-reviewer-result.md. |

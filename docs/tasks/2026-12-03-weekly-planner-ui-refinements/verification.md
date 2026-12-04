# Verification

Environment: Windows 11 Home 10.0.26300; Gradle daemon JDK 21 per gradle-daemon-jvm.properties (README);
Node.js for tools/workflow. Device: emulator-5554 (sdk_gphone64_x86_64). A personal phone (SM-S918B) is
connected and is not used.

## Emulator original settings — read 2026-12-03T15:35Z (restore after walkthrough)

emulator-5554: AVD Pixel_8, Android 16 (API 36), 1080x2400 @ 420dpi. font_scale 1.0; night mode no;
accelerometer_rotation 1; user_rotation 0; show_ime_with_hard_keyboard 0; enabled_accessibility_services
null. TalkBack (com.google.android.marvin.talkback) is installed. app.dayflow is already installed; it is
updated with `install -r` only, never cleared or uninstalled.

## V-00 Baseline before changes — 2026-12-03T14:55Z

- Content: 4a2ddac, clean tree except this task's new audit records (excluded from fingerprint).
- Fingerprint before/after: d3c0c69a3f988482cf7ce562091e98e33e04875d36030a8b007e6a6d0edb88af (unchanged).
- Command (apps/mobile): `.\gradlew.bat :composeApp:testAndroidHostTest --console=plain -q` — exit 0.
- Result: 15 suites, 168 tests, 0 failures, 0 errors, 0 skipped
  (composeApp/build/test-results/testAndroidHostTest/).
- Purpose: establishes that the starting branch passes host tests; it verifies nothing about this task.

## V-01 Test writer host tests — 2026-12-03T18:24:52Z–18:25:06Z (agent-run, see agents/005)

- Planner suite: 12 suites, 137 tests, 0 failures (exit 0). Full `:composeApp:testAndroidHostTest`:
  20 suites, 235 tests (168 + 67), 0 failures, 0 errors, 0 skipped (exit 0).
- Mutation runs in a throwaway copy: A 15 failed, B 15 failed, C 11 failed (planner suite of 137).
- Not coordinator-reproduced here; superseded by V-03 on the content to be committed.

## V-02 Emulator walkthrough 1 — 2026-12-03T16:58Z–19:13Z (dayflow-ui-review, coordinator)

- Device: emulator-5554 only (every adb call passed `-s emulator-5554`; helper script in the session
  scratchpad). The personal phone was not touched. App data was not cleared; the app was updated with
  `install -r`. Existing tasks in the current week were left alone; test tasks were created in the
  cross-year week 28 Dec 2026 – 3 Jan 2027 and the following weeks.
- APK: `.dayflow/ui-review/walkthrough1.apk`, a copy of the implementer's `androidApp-debug.apk` built
  2026-12-03T16:55:13Z, SHA-256 CBD24803309CB25C83376377F46BAD38B158DDBB5E77EB84517253D74AA825E7.
  Product sources (30 files under composeApp/src/commonMain, androidMain and androidApp/src) were last
  modified at 16:54:21Z and were not changed during the walkthrough; product-source hash (sorted
  path:SHA-256 list) d76c5b8d8c98939b3cd99555254f4aa0bb832abaebebada8cdfa68bfa8544219.
- Evidence: `.dayflow/ui-review/w1-*.png` and `*.xml` dumps (ignored folder; not committed).

| Step | Area | Result | Evidence |
| --- | --- | --- | --- |
| Empty unused week (cross-year) | 3.1, 3.11, 5.2 | Pass: one "Nothing planned" line, six collapsed headers with 0/0, no per-category empty rows, no gaps between headers. | w1-02 |
| FAB → sheet | 1.1, 1.2 | Pass: plus-only FAB; sheet heading, six categories with correct icons in catalog order. | w1-03 |
| Dismiss sheet by Back, scrim tap, swipe down | 1.4 | Pass: each closes the sheet, no editor, nothing created. | (dumps) |
| Sheet open across rotation; landscape scroll | 1.2, PC-2 | Pass: sheet survives rotation; in landscape the list scrolls to Fitness. | w1-04, w1-05 |
| Choose Shopping on viewed week | 1.3, 2.2 | Pass: editor with Shopping and the viewed cross-year week; order title, category, notes, week; compact week row. | w1-06 |
| Category dropdown | 2.1 | Pass with minor finding F-2: six options with icons; selected item not marked. | w1-07 |
| Change → inline arrows | 2.3, U-03 | Pass: arrows move one week per tap. | w1-08 |
| Blank title, long notes focused, title offscreen, Save | 4.1–4.4 | Pass: title scrolled into view, focused, keyboard open, "Enter a title." shown, notes kept. | w1-09, w1-10 |
| Discard dialog across rotation | 2.x | Pass: dialog and field contents survive rotation. | w1-11 |
| Save into viewed week (Fitness) | 3.8 | Pass: Fitness expanded at 0/1, empty-week line gone. | w1-12 |
| Header plus | 1.5 | Pass: opens editor preset to Work Tasks; collapsed state unchanged; Cancel creates nothing. | (dumps) |
| Reveal after save with target offscreen (11 Work tasks above) | 3.8, PC-4, U-04 | Pass: list scrolled so "Stretching" is fully visible above the FAB; count 0/2. | w1-13, w1-14 |
| Manual collapse vs completion elsewhere, editor open/close, rotation, week round-trip | 3.4, 3.5 | Pass: Work Tasks stayed collapsed through all. | w1-15, w1-16 |
| Save into manually collapsed Work Tasks | 3.8, A-13 | Pass: expanded and revealed "Work item 11". | w1-17 |
| Week controls open across rotation | 2.3, A-02 | Pass (re-checked after an inconclusive first attempt): arrows stay open after rotation. | w1-18 |
| Save to another week → "Saved to…" → Show | 3.9 | Pass: view moves to 28 Dec – 3 Jan, Fitness expanded, "Swim" fully visible above the FAB. | w1-19b, w1-20 |
| Untouched category's only task moved to next week | 3.3, U-06, PC-1 | Pass: Shopping collapsed in the source week; snackbar offered Show and Dismiss. | w1-21 |
| Force-stop and relaunch after manual collapses | 3.5 | Pass: defaults restored (populated categories expanded); tasks persisted. | w1-22, w1-23 |
| Portrait 200% light: weekly, sheet, editor with keyboard, week row | 5.2, 5.3, 2.4 | Pass: range breaks only after the dash with both dates intact; sheet fits six; Save/Cancel visible above keyboard; Change wraps. | w1-30…w1-33 |
| Portrait 200% dark: editor, weekly | 5.3 | Pass. | w1-34, w1-35 |
| Landscape 200% dark: weekly, sheet, editor with keyboard | 5.3, PC-2, 2.4 | Pass with minor findings F-4, F-5: range on one line; sheet scrolls to Fitness; Save/Cancel visible. | w1-36…w1-39 |
| Landscape 100% dark: weekly, edit existing | 5.3 | Pass. | w1-40, w1-41 |
| TalkBack | 3.7, 4.4, 5.1 | NOT VERIFIED: TalkBack was enabled briefly, but adb taps bypass touch exploration (the tap toggled the header; TalkBack focus stayed on the week range), so spoken output could not be observed. | w1-50, w1-51 |

Findings (all minor; none blocks the acceptance criteria):

- F-1 Week navigation: the arrow row shifts vertically between weeks with and without a relative label
  ("This week"/"Next week"/"Last week").
- F-2 Category dropdown: the menu does not mark the currently selected category.
- F-3 Accessibility: the "Next week" relative subtitle and the next-arrow content description are the same
  text, which is ambiguous for screen-reader users (the walkthrough harness itself tapped the wrong node).
- F-4 Landscape at 200% text: the pinned week header takes about a third of the height, leaving about
  three list rows (usable but tight; PC-11 fallback not applied).
- F-5 Landscape at 200% text with the keyboard open: the focused title field's floating label is slightly
  clipped under the editor top bar.
- Open risks carried from implementer/test writer: fixed 80 dp FAB clearance for the reveal (not measured;
  ignores a snackbar); a pending reveal can fire later if the target category is collapsed before the
  screen handles it.

Limitations: uiautomator dumps do not expose state descriptions or error semantics, so header
state/count announcements, the Collapse/Expand action label and field error semantics are verified by
code review and host-tested strings only, not by spoken output. A CATEGORY focus request cannot be
produced on a device (PC-5). Visible focus and scrolling were observed on the emulator only; host state
tests do not prove them.

Device restore — 2026-12-03T19:13:06Z: enabled_accessibility_services deleted (reads null, as
originally), accessibility_enabled 0 (original value was not read before the TalkBack attempt; 0 is the
state with no enabled service), user_rotation 0, accelerometer_rotation 1, night mode no,
show_ime_with_hard_keyboard 0, font_scale 1.0 — all read back and match the original settings above.
Session-only expansion choices in the app were changed by the walkthrough; no stored data was cleared.

## V-03 Shared check, full host tests, full build — 2026-12-03T19:38:13Z–19:40:25Z (coordinator, dayflow-test)

- Content: 4a2ddac plus the uncommitted implementer and test-writer changes (13 modified, 8 new files
  under apps/; same product sources as V-02, last modified 16:54:21Z).
- Fingerprint before (19:36:56Z) and after: d28c437e64111d3753ab5f620914cfb44589ac89bd41eef2b77b41264d967801
  (unchanged).
- Environment: Windows 11 Home 10.0.26300; Gradle daemon toolchain JDK 21 (gradle-daemon-jvm.properties);
  PATH java is OpenJDK 25.0.4.1 (not used by the daemon).
- `.\gradlew.bat :composeApp:checkSharedSources :composeApp:testAndroidHostTest --console=plain`
  (apps/mobile): exit 0; both tasks UP-TO-DATE against the test writer's 18:25Z execution with identical
  inputs.
- `.\gradlew.bat build --console=plain` (apps/mobile): exit 0, BUILD SUCCESSFUL in 2m 3s, 126 tasks (25
  executed). It re-executed `:composeApp:testAndroidHostTest`: 20 suites, 235 tests, 0 failures, 0 errors,
  0 skipped (result XML timestamps 19:39:08Z–19:39:28Z, composeApp/build/test-results/testAndroidHostTest/).
  checkSharedSources UP-TO-DATE (passing). Lint (androidApp): 0 errors, 2 warnings, both pre-existing in
  files this task does not change: OldTargetApi (androidApp/build.gradle.kts:18) and
  MissingApplicationIcon (AndroidManifest.xml:4). Report androidApp/build/reports/lint-results-debug.txt.
- Covers: compilation of all source sets, shared-source rule (no android.*/dalvik.* in shared sets), all
  host state tests for criteria listed in agents/005, lint. Does not cover visible focus, scrolling,
  layout or spoken accessibility output (see V-02); java.* and Android-only androidx imports in shared
  code are checked by code review, not by checkSharedSources.
- Superseded for the final content by V-04 (after repair round 1).

## V-04 Shared check, full host tests, full build after repair round 1 — 2026-12-03T20:58:52Z–20:59:52Z (coordinator)

- Content: V-03 content plus repair round 1 (agents/007) and the A-17 comment edit in PlannerUiState.kt.
- Fingerprint before and after: 5a0918e80e13d77f9fe4d02ebeaa07aa9dcff3b2e718c4b12d80c3b8c9578d6a (unchanged).
- `.\gradlew.bat :composeApp:checkSharedSources --rerun --console=plain` (apps/mobile): exit 0, task executed.
  (`--rerun` because an Android Studio Gradle process was also active and could leave the task UP-TO-DATE.)
- `.\gradlew.bat build --console=plain` (apps/mobile): exit 0, BUILD SUCCESSFUL in 56s; testAndroidHostTest
  executed: 20 suites, 239 tests (235 + 4), 0 failures, 0 errors, 0 skipped (XML 20:59:11Z–20:59:29Z).
  Lint: 0 errors, the same 2 pre-existing warnings as V-03.
- Debug APK: androidApp-debug.apk built 20:46:00Z by the repair implementer, SHA-256
  6747DCCC5C9461621DF19F728CC521A90CD98CF40BC255B3ACFA385D21B32FCF; `build` left packaging UP-TO-DATE after
  the comment-only A-17 edit (identical compiled output), so this APK matches the V-04 content. Copied to
  `.dayflow/ui-review/walkthrough2.apk`.

## V-05 Emulator walkthrough 2 (affected steps on the final APK) — 2026-12-03T21:02Z–21:17Z (coordinator)

- emulator-5554 had disappeared from adb (emulator process not running) after walkthrough 1; the coordinator
  restarted the same AVD (Pixel_8, `emulator -avd Pixel_8`, no wipe or snapshot flags) and confirmed it
  attached as emulator-5554 with `emu avd name` = Pixel_8 before use. The personal phone was not attached.
  Installed walkthrough2.apk with `install -r`; no data cleared. All adb calls used `-s emulator-5554`.

| Step | Fix | Result | Evidence |
| --- | --- | --- | --- |
| Header order, current week | A-15 | Pass: arrow row, then range heading, then "Current week". | w2-01 |
| Next-arrow bounds over current → next → +2 → +3 weeks | CR-2 / F-1 | Pass: identical bounds [975,175][1038,238] in all four weeks, with and without a relative label. | dumps; w2-02 |
| Heading description | CR-3 / F-3 | Pass: "7 to 13 December 2026, Next week"; distant weeks speak only the range; the visible relative label no longer appears as a separate accessibility node. | dumps |
| Portrait 200% light, cross-year week | A-15, 5.2 | Pass: range wraps only after the dash; arrows stay at the top. | w2-03 |
| Landscape 200% dark, cross-year week | A-15, F-4 | Pass; range on one line; list space still about three rows (F-4 unchanged, documented). | w2-04 |
| Category menu, dark mode | CR-4 / F-2 | Pass: current category (Events) in bold primary text, readable on the dark menu; its clickable item node reports checked=true (Compose's mapping of the selected state). | w2-05, w2-05.xml |
| Blank title Save | CR-1 regression | Pass: title EditText focused, "Enter a title." shown. | w2-06 |
| Save into offscreen Fitness from list top | reveal regression | Pass: new row [1821–1884] fully above FAB top 2190; Fitness 1/5. | w2-07 |

- Not exercised: CR-1's interrupted-scroll path (needs a drag during the programmatic scroll; host tests
  cannot cover the effect) and CR-5's collapse-during-reveal (host-tested only); TalkBack speech remains
  NOT VERIFIED.
- Observation (not a change in this round): a new-task editor does not focus the title automatically; the
  user taps it. This matches the pre-existing editor behaviour and is outside this task's criteria.
- Device restore (walkthrough 2) — 2026-12-03T21:17:45Z: font_scale 1.0, user_rotation 0, accelerometer_rotation 1, night
  mode no, show_ime_with_hard_keyboard 0, enabled_accessibility_services null (read back). The emulator is
  left running. Test tasks were added to weeks from 28 Dec 2026; no stored data was removed.

## V-06 Final checks on the content to commit — 2026-12-04T04:48:23Z–04:50Z (coordinator)

- Content: V-04 content plus the docs stage (README.md, docs/DECISIONS.md, V1_SPEC.md, ARCHITECTURE.md,
  IMPLEMENTATION_PLAN.md) and the A-18 comment-only edits (TaskGrouping.kt:8, PlannerUiState.kt:63).
- Fingerprint before and after: 639581554bd2f49ed2962cc096f427f4008c9f2d7e5f78b1d5f8f9243da838fe (unchanged).
  Delta from V-04's fingerprint: documentation and two KDoc comments only (reviewed).
- `.\gradlew.bat :composeApp:checkSharedSources --rerun --console=plain` (apps/mobile): exit 0, executed.
- `.\gradlew.bat build --console=plain` (apps/mobile): exit 0, BUILD SUCCESSFUL in 53s. compileAndroidMain
  re-ran for the comment edits; `testAndroidHostTest` and packaging were UP-TO-DATE because the compiled
  output is identical, so V-04's 239 passing tests and the walkthrough-2 APK (SHA-256 6747DCCC…32FCF) apply
  to this content. Lint report UP-TO-DATE (0 errors, 2 pre-existing warnings).
- `node --test tools/workflow/workflow.test.mjs` (repo root): exit 0, 17 tests, 17 pass, 0 fail.
- `node tools/workflow/validate.mjs`: exit 0, "Workflow definitions and required files are valid."
- Final evidence for the commit: V-04 (host tests, build), V-05 (emulator, final APK), V-06 (current
  content). Not verified: TalkBack speech; CR-1 interrupted scroll and CR-5 collapse-during-reveal on a
  device; CATEGORY focus on a device (PC-5).
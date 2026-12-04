# Code review of the uncommitted change (base 4a2ddac) — dayflow-code-reviewer, returned 2026-12-03T20:04Z

Verbatim report (also saved as agents/006-code-reviewer-result.md). Brief: agents/006-code-reviewer-prompt.md.
Finding IDs CR-1..CR-9 are used in decisions.md.

---

No blocking findings in the reviewed scope. There are two should-fix items (CR-1, CR-2) and seven optional ones. I reviewed the current sources, which V-02 says are the same product sources used for walkthrough 1 and V-03. My view of how things look on screen comes from the code and V-02 only; I did not see the app myself.

## Findings

**CR-1 — should-fix (Compose correctness: focus stealing).** `apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\TaskEditorScreen.kt:96-108`
- **What happens:** `bringIntoView()` stops with a `CancellationException` whenever its scroll is interrupted. Two things interrupt it:
  - the user drags during the scroll;
  - the user taps another field, whose own bring-into-view request cancels the older one because the two areas don't overlap.
- When that happens, `onFocusRequestHandled` is never called, so `focusRequest` stays set. Nothing re-runs it until the editor screen is composed again.
- **Failure scenario:** blank title, Save, the title scroll starts, the user taps into Notes and types, then rotates or switches dark mode. The effect runs again with the stale request: focus jumps back to Title and the form scrolls away from where the user was typing.
- `RevealEffect` (`WeeklyPlannerScreen.kt:251-260`) already handles this case; this effect doesn't.
- **Fix:** handle it the same way. Wrap `target.view.bringIntoView()` in `try { … } catch (e: CancellationException) { ensureActive() }`, then acknowledge. The simpler alternative is to acknowledge right after `requestFocus()`.

**CR-2 — should-fix (F-1, the main navigation buttons move).** `WeeklyPlannerScreen.kt:145-152` (relative label is composed only sometimes) and `:153-170` (arrow row)
- **What happens:** the relative label only exists for last, this and next week. Moving from "Next week" to the week after, or from "Last week" to the week before, removes one line, so the arrow row jumps up. At 200% text that is roughly 40 dp, close to a whole 48 dp touch target, so a second quick tap on the same arrow can miss.
- The range can also change line count between weeks at 200% text, which moves the row too. Short ranges like "7 – 13 Dec 2026" may fit on one line; V-02 saw the cross-year range wrap. I haven't seen this second cause on a device.
- **Minimal fix:** always reserve the label line with `Text(relativeWeekLabel(...) ?: "", …)`, with no semantics when it is empty.
- **Complete fix:** put the arrow row above the range and label. That covers both causes and adds no height, which matters for F-4. It contradicts PC-11 ("the navigation row below"), so it needs to be recorded as an agent decision.

**CR-3 — optional, recommended (F-3, duplicate spoken label).** `WeeklyPlannerScreen.kt:145-152`, `:167-169`; `PlannerText.kt:19`, `:54`
- In next week, the subtitle and the next arrow are both read as "Next week". The duplicate already existed at 4a2ddac (the old "Next ›" button had the same description). Now the arrow has no visible text, so sighted users and the uiautomator harness can no longer tell them apart either.
- **Fix that keeps plan 5.1's labels:** add the relative label to the heading's description (`"${describeWeekRange(week)}, $label"`) and `clearAndSetSemantics {}` on the subtitle.
- **Alternative:** relabel the arrows "Show previous week" / "Show next week" and record the decision.

**CR-4 — optional (F-2, current category not marked in the menu).** `TaskEditorScreen.kt:272-284`
- Inside the menu, TalkBack users can't tell which category is the current one. The field itself does read the value.
- **Fix:** add `Modifier.semantics { selected = category == selected }` to each item, plus a visible marker. Bold or primary-coloured text avoids adding another icon. Otherwise document it.

**CR-5 — optional (open risk: reveal fires late).** `WeeklyPlannerViewModel.kt:97-98`; `WeeklyPlannerScreen.kt:247-248`, `:254-259`
- **Failure scenario:** Save into the viewed week, then collapse that category while the reveal scroll (about 300 ms) or its one-frame wait is still running.
  1. The row index becomes null, so the effect is cancelled without acknowledging.
  2. `pendingReveal` stays set until the week changes.
  3. Expanding the category minutes later makes the list jump to the task.
- **Fix:** have `toggleCategory` clear `pendingReveal` (a manual toggle means the user has taken over), and add a host test. This adds one clearing condition to plan 003 item 2.

**CR-6 — optional, document (open risk: fixed 80 dp clearance).** `WeeklyPlannerScreen.kt:61-62`, `:267-275`; `WeeklyPlannerViewModel.kt:349-351`
- The 80 dp figure is right for a standard 56 dp button with a 16 dp margin.
- **Failure scenario:** a snackbar is still showing when a reveal runs. `onSaved` keeps the existing message, so this happens on a save into the viewed week while an earlier "Saved to…" or "Couldn't mark…" message is still up. Material 3 puts the snackbar above the floating button, so the revealed row can end up under the snackbar.
- This is rare, and measuring the real position needs layout plumbing. I'd list it as a limitation.

**CR-7 — optional (test coverage lost in adaptation).** `WeeklyPlannerRepositoryIntegrationTest.kt:86-88`; `WeeklyPlannerEditorTest.kt:38-42`
- At 4a2ddac, the integration test's `selectCategory` really changed the category (from none to Personal Development), end to end with Room. Now it starts on Personal Development and selects the same one, so the call does nothing. `startValidTask` has the same issue.
- No test now changes a new task's category through the dropdown and checks the stored category, `hasUnsavedChanges` or the discard prompt. The edit path is still covered at `WeeklyPlannerEditorTest.kt:414-436`.
- **Fix:** start the integration test with `startNewTask(Category.WORK_TASKS)` and keep the select call. Add a commonTest: choose a different category, then assert `hasUnsavedChanges`, the discard prompt and the saved draft's category.

**CR-8 — optional (no-break spaces typed invisibly).** `WeekLabels.kt:9`; `WeekLabelsTest.kt:41-44`, `:53`, `:56`, `:65`
- The no-break spaces are typed as literal characters, which look identical to normal spaces. If an editor ever normalises them, the exact-string tests change in step with the code.
- **Fix:** write them as `' '` / `" "`.

**CR-9 — optional (licensing note for the docs stage).** `PlannerIcons.kt:10-17`
- The icon paths are copied Apache-2.0 material, and the source comment is present.
- The repo has no LICENSE or NOTICE file. The Apache-2.0 libraries already in the APK raise the same point, so this isn't a new kind of gap.
- Suggest the docs stage records the copied icons next to P-12 (A-07).

## F-1 to F-5 and open risks: fix now or document

| Item | Recommendation | Reason |
| --- | --- | --- |
| F-1 | Fix now (CR-2) | Moving touch target on the main navigation; the fix is a few lines |
| F-2 | Fix if cheap (CR-4), otherwise document | The field already shows the value |
| F-3 | Fix now (CR-3) | Small semantics change |
| F-4 | Document for the user's review | The pinned header was chosen per A-08 / PC-11. The PC-11 fallback (header scrolls with the list) is a structural change better decided after hands-on review. The arrows-first variant of CR-2 avoids adding height |
| F-5 | Document | Landscape plus keyboard plus 200% text leaves less height than the title field needs; the layout can't fix that |
| 80 dp clearance | Document (CR-6) | Rare, and fixing it is costly |
| Late reveal | One-line fix (CR-5), or document | Cheap to remove |
| Focus vs keyboard timing | Document as unverified timing | Fix CR-1 for the interruption case |
| "Change" replaced by arrows | Document as unverified with TalkBack | Optional: move focus to "Move to previous week" only when Change is clicked, not on rotation, or it steals focus |

## Checked, no problem found

- **Shared code:** no `java.*`, `android.*` or `dalvik.*` in commonMain or commonTest, no new dependencies, nothing changed under `data/`, `task/`, `schemas/`, Gradle files or `FakeTaskOperations`.
- **Category-first creation:** `startNewTask` requires a category and `EditorFields.category` can't be null. Choosing a category closes the chooser and opens the editor in the viewed week. Dismissing creates nothing. The chooser can't open while an editor is open. The header plus is a separate button from the toggle.
- **Expansion:**
  - The default rule is applied live (U-06).
  - Choices are kept per week in the ViewModel and survive editor round-trips (A-01, D-25).
  - Save and Show clear the destination's recorded choice (A-13); Show selects the week first, then reveals.
  - Changing week drops the reveal; acknowledging with an old id is ignored.
  - Counts come only from the latest storage emission.
- **Validation:** focus goes to the first error in title, category, notes order (matches the `TaskInputField` enum order), with a new id per failed save. There is no request on success, storage error or missing task.
- **Preserved behaviour:** limits, multiline notes, the duplicate-save guard, retry banner, discard prompt, read-only while saving, D-15 ordering.
- **Compose:**
  - Reveal: keyed on `(reveal.id, index)`, waits a frame before measuring, and handles cancellation correctly.
  - "Fully visible" check: correct against the list's viewport end; the 80 dp clearance matches the button's real position.
  - List keys: unique.
  - Insets: the header handles the status bar and side cutouts.
  - Integration test: no flakiness from the multi-step `onSaved`, because all reads go through the single-threaded main stand-in.
- **Accessibility in code:**
  - `heading()` on category headers and the week range, with `describeWeekRange`.
  - Each header announces its state, a click label and the count in words, with no live region.
  - Error semantics on title, notes and category.
  - Labels on the add button and icon buttons.
  - Touch targets at least 48 dp (sheet rows 56 dp).
- **Icons:** loaded from the original path strings via the common path parser, with source and version comments.
- **Tests:** new tests check behaviour, not internals; the test writer's mutation runs back that up. The adapted editor test keeps its PC-8 assertions. Losing the "category missing" case is expected now that a category is always set; the "category unknown" rejection test covers the dropdown error.
- **Leftovers:** no debug output or TODOs.

## Evidence gaps

- **Shared-code boundary is unproven for some APIs:** composeApp has only an Android target, so commonMain is compiled against Android libraries. I couldn't confirm from source that `ExposedDropdownMenuBox` / `ExposedDropdownMenuAnchorType` / `menuAnchor` and the `rememberBottomSheetState` call in `CategoryChooserSheet.kt` are available to shared code in Compose Multiplatform. Everything else used is standard shared API. Checking the material3 common metadata would settle it.
- **Category focus:** whether focusing the read-only category field works at all, and whether it opens the menu, is unverified (code only, PC-5).
- **Not observed:** TalkBack speech, header state and count announcements, and error announcements.
- **Timing:** the CR-1 interruption path and the snackbar-overlap case were not exercised. The cross-month range wrapping at 200% in CR-2 is inferred, not seen.

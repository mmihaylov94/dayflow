# v1 functional specification

This specification makes the [product requirements](PRODUCT_SPEC.md) implementable. Details marked **proposed default** can be changed during review without changing the agreed product scope.

## Weekly screen

- Open on the current week on a fresh app launch. Keep the selected week during ordinary navigation to and from the task editor.
- Display an explicit date range including enough year information to distinguish weeks across New Year.
- Provide previous-week, next-week and return-to-current-week controls.
- **Confirmed (D-13, D-14):** weeks run Monday through Sunday. Determine the current week from the device's local date. A task's assigned week is a calendar date (its Monday), not a timezone-dependent timestamp; changing the timezone or clock never moves a task.
- Group tasks in this order: Work Tasks, Personal Development, Events, Shopping, Random, Fitness.
- **Proposed default (P-02):** show all six category headings, with a small empty-state message where necessary. Implemented as proposed; awaiting review.
- **Confirmed (D-15):** within each category, show incomplete tasks first, then completed tasks, oldest-created first within each group. Use ID as a stable tie-breaker. The shared ordering is implemented, and the weekly planner screen shows it.
- Each task displays its title and completion control. Distinguish completion with a checked control and text styling, not color alone. Notes are available in the editor; a small indicator can show that notes exist.
- Provide an Add task action. Tapping the task body opens its editor; tapping the completion control changes completion only.
- A week with no tasks remains usable and offers a clear Add task action.

## Task editor

| Field | Behavior |
| --- | --- |
| Title | Required. Trim outer whitespace; reject an empty or whitespace-only title. |
| Category | Required. Select exactly one of the six fixed categories. |
| Notes | Optional plain text, including multiple lines. No formatting, attachments or checklist parsing. |
| Week | Required. Default to the week currently being viewed; allow moving to another week. |

Confirmed limits (D-11, D-12): title at most 200 and notes at most 10,000 Unicode code points, inclusive, measured by shared validation. The title is counted after trimming; notes are counted as stored. Internal title whitespace, including line breaks, is preserved, and so are notes line breaks. Blank notes are stored as absent. Validation reports all field errors together. A visible symbol can be several code points (a flag counts 2, a family emoji 7).

**Confirmed (D-24):** starting from a category preselects it; the general Add action requires an explicit category selection.

Save validates and persists the whole task before closing. Repeated taps must not create duplicates: the repository creates one new task per create call, so the planner UI prevents duplicate submissions (D-21). On failure, retain entered values and show a retryable error. Cancel does not save. **Confirmed (D-23):** prompt before discarding unsaved changes.

Editing a task retains its ID, creation time and completion state unless the user explicitly changes completion. Moving it to another week removes it from the old week's view and places it in the new one.

## Completion and deletion

- Completion records a completion timestamp. Reopening clears it.
- Completed tasks remain in their assigned category and week.
- No automatic task movement happens at a day or week boundary.
- **Confirmed (D-16):** deletion physically removes the task from local storage. v1 has no trash or restore screen.
- Future UI: deletion requires confirmation naming the task. Cancel preserves it; confirmation removes it.
- If a storage operation fails, do not show a successful result that was not saved.

## Accessibility and presentation

Use standard Material controls and system theme behavior. Label navigation and completion actions for screen readers. Support large text, readable contrast and long titles without obscuring task controls. The week range and task category must be understandable without color cues. These are quality requirements, not additional product features.

## Acceptance criteria

| ID | Scenario and expected result |
| --- | --- |
| AC-01 | Fresh launch selects the current local week and shows all six categories. |
| AC-02 | Previous/next controls select adjacent weeks, including year boundaries; current-week control returns correctly. |
| AC-03 | Saving a valid task places it in the selected week and category; restarting retains it. |
| AC-04 | Empty titles, missing categories and over-limit text cannot be saved; entered content remains available to correct. |
| AC-05 | Notes can be absent or multiline and retain their content after editing and reopening. |
| AC-06 | Editing title, category or week updates the same task without creating a duplicate. |
| AC-07 | Completing and reopening persist correctly; completed tasks remain visible in their week. |
| AC-08 | Unfinished tasks remain in an old week after the current week changes. |
| AC-09 | Canceling deletion preserves the task; confirming deletion removes it after restart as well. |
| AC-10 | Create, edit, move, complete, reopen, delete and navigation all work without network access. |
| AC-11 | A failed save keeps the editor contents and provides an error; rapid Save taps produce one task. |
| AC-12 | `[Mon]` in a title remains plain text and does not change task placement or trigger a reminder. |
| AC-13 | Large text and screen-reader labels allow navigating weeks and completing a task. |

## Release boundary

v1 is ready when the acceptance criteria pass on Android, local persistence is verified on a device or emulator, and the user has reviewed the weekly workflow. No backend, web or AI feature is needed to meet this boundary.

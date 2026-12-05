# Dayflow Android design and UX

**Approved visual direction for v1.** Use the **I2 Damson palette and centered weekly header** with the **original Iris category and task rows**. The new-task and edit-task screens share a compact header and a full-width bottom action row. This document defines the design target. The [v1 specification](V1_SPEC.md) defines functional acceptance and the [decision log](DECISIONS.md) records the product decisions.

**Implementation status:** implemented in the Android app (planner, editor, category sheet and dialogs), with automated checks passing. Device acceptance was checked on a Pixel 8 emulator (Android 16) on 2026-12-05 in light and dark themes, at 200% text, 360 dp width, short landscape, split screen and with 3-button navigation, including AC-17 with the keyboard open. A committed test-only harness also verified Retry for load, save, delete and completion and the Notes and Category validation errors at 200% text in landscape with Gboard (for Category, Gboard closes when focus moves to the read-only field). Dayflow stays left-to-right under an Arabic locale and Force RTL. A spoken TalkBack walkthrough is still outstanding (owner, manual) (task audit: `docs/tasks/2026-12-05-android-redesign/`). Known limit: on a phone in landscape with the keyboard open, the editor's top bar scrolls with the form and the focused field's label scrolls out of view. At default text size with a standard docked keyboard the complete error shows above the pinned actions, with the keyboard open and about 2 dp of the field's top under the status bar. At 200% text in landscape with the keyboard open, Save shows the complete error above the pinned row, with about 32 dp of the field visible and its top and label scrolled out of view (both checked on a Pixel 8 emulator). Remaining limit: at 200% text, if Save is tapped with the keyboard closed and the keyboard opens afterwards, the error can end up behind the pinned row. A taller keyboard was not checked.

**Milestone v1.1 UI status.** Implemented in `commonMain`: the compact week header, the due overview, the due label on rows, the editor's Due date and Repeat rows, the date picker and the scope dialogs. On 2026-12-05 they were checked on an Android 16 emulator (task audit `evidence/emulator-acceptance.md`): the header at 100% and 200% text and across New Year, the overview with none, one and five due tasks (also at 200% text), the editor with the keyboard open, the recurring-task editor and the scope dialogs, with screenshots of the current week, another week and the recurring editor. **Not checked:** spoken TalkBack. The header is a confirmed requirement (D-33). The overview, the Due date and Repeat rows, the date picker, the scope dialogs, the header's pill shape and padding, and the due-label colour are **implementation defaults pending owner review** (P-21), not approved targets. Where this guide still describes the v1 centered header with a "This week" action, the milestone rows below take precedence.

The [design comparison](design-comparison.html) preserves exploratory alternatives, including the I2 palette/header reference. It is not the final combined design: its editor actions and some category-row details predate the approved choices. This guide is authoritative for the selected layout and behavior; use the written row order and icon list below rather than copying an alternative wholesale.

## Weekly planner

| Region, top to bottom | Appearance and interaction |
| --- | --- |
| Week header · I2 Damson (compact, D-33) | A full-width plum surface extends behind the status bar. Below the safe inset, one row: Previous week at the start, the date range in the center, Next week at the end. There is no "This week" action and no relative label. Away from the current week, the range and a 20 dp return icon form one pill-shaped button of at least 48 dp that selects the current week; on the current week the range is a heading with no tap action. Keep the header pinned as the task list scrolls. |
| List surface · original Iris | One continuous white panel meets the plum header with rounded upper corners. The panel spans the width of the phone. Category headers and tasks share the same background, with thin inset rules between rows. |
| Due overview (current week only, P-21) | At the top of the scrolling list. "Due today" appears only with unfinished tasks due today: a header with the name and count, up to three task rows with checkboxes and no swipe, and a text "Show all N" that expands inline. A collapsed "Overdue (N)" row with a chevron follows. Empty sections are hidden, and a load failure shows one inline "Couldn't load due tasks." row with Try again. Other weeks show no overview. When the list is at the top, a new or growing overview stays in view. |
| Category row · original Iris | From the leading edge: disclosure chevron, bare outline category icon, semibold category name, trailing completed/total count, separate plus. Use a right-pointing chevron when collapsed and a downward one when expanded. Align counts and plus buttons down the list. Icons sit directly on the surface and counts are plain text. |
| Task row · original Iris | Place the square checkbox in the leading column and the regular-weight title next to it. Let long titles wrap. A task with a deadline shows a text due label under the title: "Due today", "Due Fri 11 Dec" or "Overdue · 4 Dec" (P-21). Overdue uses the error colour; the other labels use secondary text. The words carry the meaning. A completed row has a Damson checked box and legible struck-through text. The checkbox toggles completion and the task body opens the editor. |
| Add button | Place a circular, plus-only floating action button at the bottom end, 16 dp inside the safe area. Use the primary fill and on-primary icon. Reserve enough scroll space for the last task to be fully visible above the button and any visible snackbar. |

Open on the current local Monday–Sunday week. Tapping the range from any other week returns to it. Show enough year information to distinguish a cross-year range. Wrap only between complete dates.

Keep the six categories in catalog order: Work Tasks, Personal Development, Events, Shopping, Random and Fitness. Use the corresponding outline briefcase, leaf, calendar, cart, sparkle and dumbbell from the original Iris row reference. Pair each icon with its text name. An empty category starts collapsed and a populated one starts expanded. Manual expansion choices apply to that week for the session. Keep the count visible in both states. Within each category, list unfinished tasks with a deadline first (earliest first), then unfinished tasks without one, then completed tasks; oldest created first within each group.

## Task editor

Use the same layout for **New task** and **Edit task**. The screen has three independent regions.

| Region | Layout and behavior |
| --- | --- |
| Compact top bar | Use the Damson header color. Place a leading Back arrow and the screen title, “New task” or “Edit task”, together on a single line at the start. These are the only app elements in the header. Start at 48 dp high below the status-bar inset and grow for large text. |
| Scrollable form | Use the Iris content surface. Stack **Title**, **Category**, **Notes (optional)**, **Week**, **Due date** and **Repeat** with persistent labels and outlined fields. Category opens the six-item selector. Notes accepts multiline text. Week shows the range and a separate **Change** action that reveals previous/next week controls. **Due date** (P-21) offers Today, Tomorrow and Pick date chips (a Material date picker) and a Clear button, with the value shown as "Fri 11 Dec 2026" or "None"; Clear is disabled while a repeat is set. **Repeat** offers None, Daily and Weekly chips with the rule in words below. Choosing a repeat without a due date opens the picker titled "Choose the first due date". For an existing task only, place a start-aligned error-colored trash icon at the end of the form, after Repeat. |
| Pinned bottom actions | **Cancel** on the left and **Save** on the right share one full-width row. Each button fills half the available width after 16 dp side gutters and an 8 dp gap. Use an outlined Cancel and a primary-filled Save, each at least 48 dp high. Anchor the row above the navigation inset or the open keyboard. Give the form enough bottom clearance to scroll its last control and any validation errors above the row. |

Back, system Back and Cancel follow the same exit rules. A clean form closes immediately. A dirty form asks “Discard changes?” and offers **Keep editing** and **Discard**. Save validates the entire form, shows all inline errors, and brings the first invalid field into view with focus. Keep entered values through retryable failures. Prevent duplicate writes while a save or delete is in flight.

## Color, type and dimensions

The approved light palette takes its header and primary directly from I2. The remaining roles and measurements are implementation defaults. The dark column translates the same palette for the system dark theme. Use semantic roles consistently across screens.

| Role | Light | Dark | Use |
| --- | --- | --- | --- |
| Header / on-header | `#553249` / `#FFFFFF` | `#412838` / `#F8EEF3` | Week controls, editor Back and screen title |
| Secondary header text | `#F2DEE9` | `#D3C3CD` | Retained palette token; the compact header no longer uses it (C-10) |
| Primary / on-primary | `#673952` / `#FFFFFF` | `#EEB7D3` / `#401B31` | FAB, checked control, Save, confirmation Delete |
| Surface / on-surface | `#FFFFFF` / `#231E22` | `#201C20` / `#F8EEF3` | List panel, form, bottom action row, text and icons |
| Secondary text | `#60545C` | `#D3C3CD` | Counts, supporting text and completed titles |
| Control outline / divider | `#857781` / `#E5DFE3` | `#A698A1` / `#443A41` | Input and checkbox boundaries / decorative row separators |
| Error | `#BA1A1A` | `#FFB4AB` | Trash, invalid fields and error messages |

Use the system sans-serif and allow text to scale. Type values below are font size / line height in sp. Row heights are minimums at default font size.

| Element | Implementation default |
| --- | --- |
| Header typography | 20/28 medium for the date range; the 24/32 “This week” style and the relative label are removed (D-33). Editor title 20/28 medium. |
| List typography | Category 18/24 semibold, task title and form value 16/24 regular, count and action labels 14/20 medium. Use tabular numerals for counts where available. |
| List spacing | 16 dp content gutter, 8 dp between icon and label, 56 dp minimum category rows and 52 dp minimum task rows. Give a wrapping name or title the extra height it needs. Keep the plus aligned to the trailing edge. |
| Shape and controls | 24 dp top corners on the main panel, 8 dp outlined-field corners, pill buttons, 56 dp circular FAB, 28 dp dialog corners and 1 dp inset rules. Use 20–24 dp icons inside touch targets of at least 48 × 48 dp. |
| Form spacing | 16 dp horizontal padding, 16 dp between fields and 4 dp between label and field. Give the focused field a visible outline and put its error text directly underneath. |

## Interaction and feedback

| Action | Expected feedback |
| --- | --- |
| Add | The floating plus opens the category sheet. Choosing a category opens the new-task editor for the viewed week. Dismissing creates nothing. A category's own plus opens that editor directly and leaves expansion as it was. |
| Complete or reopen | Tapping the checkbox or swiping left to right toggles the latest shown state at release. Reveal a check for an incomplete task or a reopen icon for a completed task. Update the check, ordering and category count after storage confirms. On failure retain the previous state and offer Retry. |
| Swipe | Reveal only the active action against a neutral surface. A release beyond 40% of row width triggers it. A shorter drag, a fast short flick or a cancelled drag returns the row to rest. A qualifying swipe also returns the row to rest. Keep vertical scrolling and system edge Back available. |
| Delete | The editor trash and a right-to-left row swipe open the same dialog: **Are you sure you want to delete?** Use a text **Cancel** and a filled **Delete** in the primary color. Cancel, Back and outside tap preserve the task and any unsaved edits. Delete removes the stored task after confirmation, without saving editor changes. A failure keeps the task and offers Retry. For a recurring task the same dialog adds the scope: **Delete this occurrence** (filled) and **Delete this and following** (outlined), plus Cancel (P-21). |
| Save a recurring task | If title, category, notes or due date changed, a dialog asks "This task repeats. Which occurrences should change?" with **This occurrence** and **This and following**. If only the repeat changed, it reads "Changing the repeat changes this and the following occurrences." with only **This and following**. A week-only change asks nothing (P-21). |
| Reveal after save | For the viewed week, expand the category and scroll until the task is fully visible. Preserve accessibility focus. For another week, show “Saved to {week}.” with **Show** to navigate and reveal it. |
| Loading, empty and error | Show a distinct loading state while reading the week. Once an empty week is known, show “Nothing planned for this week yet.” once, with all six headers and add actions. On load failure, show a retry action. |

## Adaptation and design acceptance

Draw the header behind the system status bar and keep interactive elements inside safe insets. Use a single column on phones. On wide or split-screen windows, center the content with a default maximum width of 640 dp. The editor footer follows the same content width as the form. Reduce decorative vertical space in short windows before reducing space available to the list or keyboard-focused field.

Give the category toggle and category plus separate accessibility actions. Announce the name, expanded state and count in words. Read the date range with "current week", or with the return action away from the current week. Give Back, add, trash and checkbox controls meaningful names. Expose field errors, preserve visible keyboard focus and support reduced motion. Provide a tap path for each swipe action.

Before approving an implementation, verify on Android:

1. Compare the centered Damson header with I2 and the category/task order, outline icons, checkboxes and dividers with original Iris. Check a populated week, an empty week and a cross-year week.
2. Open both editor modes. Verify that only Back and the title appear at the top and that Cancel and Save share the bottom row. With the keyboard open, scroll to the last field and trigger a validation error. Both actions and the focused field must stay reachable.
3. Exercise add, move, complete, reopen, cancel, discard, delete and retry. Repeat using TalkBack and the visible alternatives to swiping. Check focus after returning from the editor, sheet and dialog.
4. Review at 360 dp width, 200% font, short landscape and split screen, in both themes. Check normal text at 4.5:1 or better, large text and essential control boundaries at 3:1 or better. Verify pressed, focused, disabled and invalid states on rendered controls.

5. Milestone v1.1: check the compact header at 100% and 200% text, on a cross-year week and away from the current week; the overview with none and with more than three due tasks plus overdue; and the editor's Due date and Repeat rows and scope dialogs with the keyboard open. Done on the emulator on 2026-12-05 (see the status above). Owner review of the P-21 defaults and a spoken TalkBack pass remain.

The [v1 acceptance criteria](V1_SPEC.md#acceptance-criteria) cover persistence and end-to-end behavior. Design references: [Android content composition](https://developer.android.com/design/ui/mobile/guides/layout-and-content/content-structure), [Material 3 theming](https://developer.android.com/develop/ui/compose/designsystems/material3), [edge-to-edge layout](https://developer.android.com/design/ui/mobile/guides/layout-and-content/edge-to-edge) and [accessibility](https://developer.android.com/guide/topics/ui/accessibility/apps).

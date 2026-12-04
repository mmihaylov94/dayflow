# Clarifications

Asked once via AskUserQuestion on 2026-12-04 (UTC session), after draft plan D001 ([agents/001-planner-result.md](agents/001-planner-result.md) section 4). All answered by the user.

## Q1 (answered)

Question: "Swipe-to-delete in the weekly list: where should the task row sit while the “Are you sure you want to delete?” dialog is open?"

Options:
- "Snap back, then dialog (Recommended)": After a full right-to-left swipe the row animates back to rest and the dialog opens; the task stays fully visible. Uses Material3 SwipeToDismissBox; simplest and lowest gesture risk.
- "Stay partly swiped": Row stays offset with the red trash showing until the dialog closes, then returns on Cancel. Needs a custom AnchoredDraggable row (no new dependency, more code and gesture risk).

User answer: "Snap back, then dialog (Recommended)"

## Q2 (answered)

Question: "How should the dialog's “Delete” confirmation button use the app's primary theme color?"

Options:
- "Filled primary button (Recommended)": Delete is a filled Button in the primary color; Cancel is a plain text button. Delete reads clearly as the main action.
- "Primary-colored text": Delete is a text button with primary-colored text (Material default), so Delete and Cancel look alike.

User answer: "Filled primary button (Recommended)"

## Q3 (answered)

Question: "What should “red” mean for the trash icons (editor button and swipe reveal)?"

Options:
- "Theme error color (Recommended)": Material colorScheme.error: strong red #B3261E in light theme, paler red #F2B8B5 in dark theme; keeps contrast in both.
- "Fixed red": The same saturated red in both themes; may contrast poorly on dark surfaces.

User answer: "Theme error color (Recommended)"

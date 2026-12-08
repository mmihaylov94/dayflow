# Implementer resume (D013, W-impl, repair round 1)

Review result: [agents/012-reviewer-result.md](012-reviewer-result.md); dispositions:
[decisions/003-review-dispositions.md](../decisions/003-review-dispositions.md). Fix the accepted items in production
code only (same ownership; no test files, no docs):

1. Minor 1: IME Next on the trailing "Add subtask" field must behave as before the change — it must not move focus to the
   Undo button or a trash button (keep trash/Undo reachable for focus requests and TalkBack).
2. Minor 2: while a horizontal drag is claimed by `periodSwipe`, tint the arrow in the drag direction (left drag → next
   arrow, right drag → previous arrow), on the Weekly header chevrons, the week picker month arrows, the date calendar
   month arrows (only when that arrow is enabled) and the compact chooser week arrows; clear on release or cancel.
   Mirror the prototype (`.weekhead[data-turn]`, `[data-swipe-picker][data-turn]` CSS ~lines 51-53, handler ~909-912).
3. Minor 3: make repeated announcements speak again (a second "Subtask removed", undoing the same title twice, repeated
   tick announcements) — e.g. give each announcement a distinct id/value.
4. Nits: EditorDraftDao KDoc names the new table; wrap the long lines at RoomEditorDraftStore.kt:23 and
   ChecklistEditorSection.kt:183.

You are the only Gradle user during this repair: run `:composeApp:checkSharedSources`, `:androidApp:assembleDebug` and
`:composeApp:testAndroidHostTest` from `apps/mobile`, and report results, the files changed, and any testable state you
added (names) so the test writer can cover it.

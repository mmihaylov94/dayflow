Assignment: D005, dayflow-planner, W-planner, resume, phase plan correction
Goal and done condition: Issue plan revision 003 that applies the accepted critique dispositions to your D002 contract. Output only the changed contract sections (interface, UI swipe row, tests, docs list) in full, and say "unchanged from D002" for the rest. Do not implement.
State: unchanged; a9b1cb2, no product edits.
Decisions: all eight findings in agents/004-critic-result.md are accepted; dispositions in decisions.md. Binding specifics:
1. Replace SwipeToDismissBox (evidence/001-swipetodismiss-source.md: onDismiss fires only after settling at ±width; confirmValueChange deprecated) with a small shared row using Modifier.draggable(Orientation.Horizontal) and an Animatable offset clamped to ±width; on drag stop, ignore velocity; |offset| >= 40% width triggers requestDelete (end-to-start / leftward) or completeBySwipe (start-to-end / rightward); always animate back to 0. Reveal from offset sign on surfaceVariant: trash (error) at the end edge, checkmark (primary) at the start edge. Disabled while the task is pending. Specify where it lives (implementer-owned file) and that it is not unit-tested (emulator only).
2. retryEditorDelete requires !isSaving; save start clears deleteFailed.
3. onMessageAction(DeletionFailed) is a no-op while the editor is open and for ids already in pendingDeletion.
4. Row pending = id in pendingCompletion || pendingDeletion (checkbox + gestures); changeCompletion ignores ids in pendingDeletion.
5. Docs list adds ARCHITECTURE.md:3 and IMPLEMENTATION_PLAN.md:3.
6. Shared dialog is internal in an implementer-owned file.
7. Trash IconButton uses IconButtonDefaults.iconButtonColors(contentColor = colorScheme.error) so disabled dims.
8. Known limit: system Back edge gesture at both edges.
Add one host test per item 2-4.
Read: decisions.md, evidence/001-swipetodismiss-source.md; your D002 plan.
Ownership: READ ONLY. Checks: NO COMMANDS.
Return: plan revision 003 (changed sections), and the final file ownership table.

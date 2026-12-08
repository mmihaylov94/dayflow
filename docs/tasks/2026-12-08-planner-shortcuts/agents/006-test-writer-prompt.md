# Test writer brief (D006, W-tests, new)

Task docs/tasks/2026-12-08-planner-shortcuts, branch feat/2026-12-08-planner-shortcuts (checked out in
c:\Users\mmiha\Programming\Dayflow; no worktree, stash, commits or push).

Write the tests in the final plan: [plan/002-final.md](../plan/002-final.md) → [agents/004-planner-revise-result.md](004-planner-revise-result.md)
("Ownership" test-writer lists, "Checks" items 4-5, acceptance criteria AC-TF45..61). Request: [prompts/001.md](../prompts/001.md).

## Ownership

You own test source sets only (`apps/mobile/composeApp/src/commonTest`, `androidHostTest`, `androidDeviceTest`): the new
files listed in the plan, the updates listed there (fake `EditorDraftStore`, `RoomEditorDraftStoreTest`,
`TaskMigrationV8Test`, `WeekHeaderLabelsTest`, `EditorFocusAcceptanceTest`, `SubtaskImeAcceptanceTest`, and others that
the change breaks), and deleting `MondayFirstDatePickerAcceptanceTest.kt` in favour of `DateCalendarAcceptanceTest.kt`.
Do not edit production code. A parallel implementer is writing it now against the plan's "Agreed interfaces" block;
write against those exact names/signatures and use the existing test helpers (`FakeTaskOperations`, acceptance
`AcceptanceSupport`, existing ViewModel test patterns).

## Checks

Do NOT run Gradle in this wave (the implementer is the sole Gradle user and production code is in flux). Write the
tests, then report. You will be resumed after the implementer joins to compile and run them against the integrated code.

Tests must be meaningful: assert the behaviour in the acceptance criteria (one gesture = one period, L-shaped and
cancelled drags do nothing, pending/overview rows never change the week, picker bounds across month and year ends,
Undo position/ID/checked state incl. after draft recovery, Save commits removals, Discard keeps the saved checklist,
checklist re-emission, `checklistPending` stores no removals, v8→v9 migration preserves data). Never weaken an
assertion to fit an implementation.

## Report

Files added/changed/deleted, which acceptance criterion each test covers, assumptions about production APIs beyond the
agreed block, and anything the plan leaves untestable on host vs device.

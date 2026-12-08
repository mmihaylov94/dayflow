/kordrun:follow-up docs/tasks/2026-12-08-planner-shortcuts

Address the two gesture findings from the review of PR #25 at 74f6fea. Use the existing checkout, recorded branch feat/2026-12-08-planner-shortcuts, and PR #25. Preserve the local delivery audit from the previous round, including records 000037 and 000038, evidence/ci/, status.md and agents/execution.md. Include it in the branch history. No additional development worktree or stash is needed.

1. An edge drag can activate a Weekly header arrow.

On Android with three-button navigation, press Previous week about 10 dp from the left screen edge, drag roughly 24 dp right, and release inside the same button. The edge guard in PlannerGestures.kt exits on pointer-down, so the button can receive the release as a tap. The existing 200 dp edge-drag test leaves the button and misses this case.

Add a device regression test that starts and ends inside the arrow, crosses touch slop, and asserts the week never changes. Check both arrows and verify a stationary tap on each still works. Preserve Android’s system Back gesture.

2. A second finger can complete a subtask or change the displayed period.

Start a right swipe on the last unfinished subtask. After the drag is claimed, put a second finger down. Move the first finger beyond 72 dp and lift it while the second is still down. The approved prototype cancels on the second contact. Android tracks the original pointer and can complete both the subtask and its parent.

Cancel the shortcut if a second pointer arrives before or after the drag is claimed. Clear the visual cue and ignore the rest of that gesture until all fingers lift. Add device regression coverage for subtask completion and period navigation. Verify that neither finger’s release triggers a tap and that the next one-finger swipe works normally.

The Android findings came from source review. Reproduce each on the reviewed head and record what actually happens. If a sequence already passes, investigate why before changing production code. Keep the approved prototype as the reference.

Return PR #25 to draft before publishing fixes. Run the relevant host and emulator checks, document the before-and-after results, and have the fixes independently reviewed. Mark the existing PR ready once Android checks and both workflow tooling checks pass on the updated head. Report the head SHA, test results and remaining limitations. Leave the merge to me.

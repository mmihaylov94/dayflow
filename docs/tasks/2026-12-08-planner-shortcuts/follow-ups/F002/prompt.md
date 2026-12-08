/kordrun:follow-up docs/tasks/2026-12-08-planner-shortcuts

Fix the remaining two-finger cancellation bug on PR #25, reviewed at 855b689. Use the existing checkout, branch feat/2026-12-08-planner-shortcuts, and PR #25. Preserve the local F001 delivery audit and include it in the branch history. Do not create another worktree, branch, stash, or PR.

Reproduce the bug on 855b689 first. Open the week picker, start a horizontal month swipe, place a second finger on the blank strip beside the drag handle, then lift the first finger. The displayed month can advance. Repeat with the second finger on the dimmed backdrop. Releasing it can also dismiss the picker. F001 documents both cases in follow-ups/F001/decisions/001-review-dispositions.md.

Fix cancellation across the week picker, date picker, and compact destination-week chooser. When a second finger lands anywhere in the picker window, including the blank handle strip, top inset, or backdrop, cancel the pending or active shortcut immediately. Clear any swipe cue and ignore both fingers until they lift. In either release order, the picker must stay open with the same displayed period and selection. The next one-finger swipe must work. Preserve ordinary one-finger backdrop dismissal, handle behavior, and Android Back. Use the approved prototype as the interaction reference.

Add device regression tests that place the second finger on the actual blank strip and backdrop. Cover contact before and after the swipe is claimed, both release orders, and recovery on the next swipe. Record which tests fail on 855b689 and pass after the fix. Run the relevant host checks and gesture tests on API 26 and 36, and have the fix independently reviewed.

Return PR #25 to draft before publishing. Update the audit with the results and resolve the F001 limitation against the new evidence. Mark the same PR ready once Android checks and both workflow tooling checks pass on the updated head. Report the commit SHA, test results, and any remaining limitations. Leave the merge to Mihail.

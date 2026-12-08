# F002 review dispositions, round 1 (coordinator, after D032)

Source: [agents/032-reviewer-result.md](../agents/032-reviewer-result.md). There are no Blocker or Major findings. Four Minors and four Nits.

| Finding | Disposition | Owner and action |
|---|---|---|
| Minor 1: the recovery swipe and the handle controls use Compose injection; there is no mid-move tint check | Accept | **Test writer.** Do the recovery swipe with `WindowTouch`. Add a no-tint check after finger 0's continued move. Add real-path controls: a one-finger handle drag moves the sheet, and a one-finger handle tap behaves as before. |
| Minor 2: picker windows cancel more than the stated rule | Accept, as a rule | **Implementer.** Make the rule explicit and simpler. In a picker window, any second finger (`ACTION_POINTER_DOWN`) cancels the whole window gesture and both fingers are ignored until all lift. This follows the owner's "ignore both fingers until they lift" and P-34 (36): multi-finger use in a picker does nothing. The post-delivery check and the refused-start flag are then unnecessary and are removed. KDoc updated. **Docs** record the rule. **Test writer** pins it with one test. |
| Minor 3: on the date dialog, a finger resting on the backdrop dismisses the dialog when it lifts last | Accept: fixed by the Minor 2 rule | The second finger's `ACTION_POINTER_DOWN` cancels and swallows, so the outside press never completes. **Test writer** adds a date-dialog resting-finger test. |
| Minor 4: gesture Back is not tested on the real path | Accept: manual | **Coordinator.** Check gesture Back on each picker on API 36 in the after walk. |
| Nit 5: the "top inset" test lands on the backdrop | Accept | **Test writer.** Rename it, or say so in the matrix KDoc. A sheet's own top inset strip exists only when the sheet reaches the status bar; none of these pickers does with the current content. The window hook covers it by construction, because the inset is part of the sheet window. |
| Nit 6: vacuous before-claim tint check | Accept | **Test writer.** Replace it with the mid-move check from Minor 1. |
| Nit 7: stale KDoc | Accept | **Implementer.** |
| Nit 8: `swallowing` is not tracked per input device | Accept: document | **Implementer.** Add a comment. The risk is low because Compose cancels on a device change. |

Repair round count for these findings: 1 of 2.

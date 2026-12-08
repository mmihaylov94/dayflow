# F002 closure dispositions (coordinator, after D036)

Source: [agents/036-reviewer-closure-result.md](../agents/036-reviewer-closure-result.md). Findings 1–3 and 5–8 are closed. Finding 4 (gesture Back) was checked by hand in the after walk; see [evidence/003-before-after.md](../evidence/003-before-after.md).

| Finding | Disposition | Owner and action |
|---|---|---|
| New Minor: a second finger during a one-finger sheet drag ends the drag, and the sheet can close | Accept as a documented exception; no code change | Checked on `emulator-5554` with real multitouch on the compact chooser. With the handle dragged about 254 px and held, adding a second finger kept the sheet open, the same as a slow one-finger release at that point. With the handle dragged about 514 px and held, adding a second finger closed the sheet, and so did a slow one-finger release at that point. A second finger therefore ends a sheet drag as if the dragging finger had lifted, and never steps a period or selects anything. Changing this would bring back the tracking state the round removed. **Docs** state the exception in AC-TF63 and D-74. |
| Nit: AC-TF63 lists picker surfaces under the main-window consequence | Accept | **Docs.** Move the picker month area, the chooser week row and the date calendar to the picker sentence. |
| Nit: DESIGN.md "the same way" wording | Accept | **Docs.** Add "with or without a swipe". |

Repair round count: this is the first round for this finding set (docs only). The code findings from D032 closed in round 1 of 2.

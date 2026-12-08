F002 docs closure (D037), APPLY mode. This resumes your D035 work.

The reviewer's closure check (`follow-ups/F002/agents/036-reviewer-closure-result.md`) accepted your edits, with one exception and two Nits. The dispositions are in `follow-ups/F002/decisions/002-closure-dispositions.md`.

1. **Exception, in AC-TF63 (`docs/V1_SPEC.md`) and D-74 (`docs/DECISIONS.md`).** A second finger that lands while one finger is dragging a sheet (by its handle, or by dragging the content down) ends that drag as if the dragging finger had lifted. The sheet then settles to the nearest state and closes if it was dragged past the threshold. Nothing steps or is selected.
   - This was checked on the API 36 emulator with real multitouch. With the handle dragged about 254 px, the sheet stayed open. With about 514 px, it closed, the same as a slow one-finger release at those points.
   - Qualify "nothing … dismisses" accordingly. Keep it short. ARCHITECTURE may get half a sentence if it states "nothing dismisses".
2. **Nit, `docs/V1_SPEC.md` AC-TF63.** Move the picker month area, the chooser week row and the whole date calendar out of the main-window consequence and into the picker sentence.
3. **Nit, `docs/DESIGN.md` (about line 173).** Make "cancels the whole gesture the same way" read "with or without a swipe", to match AC-TF63 and D-74.

Edit only those files. Return a short summary of each edit.

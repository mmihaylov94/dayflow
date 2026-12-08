I made the three closure edits in `docs/V1_SPEC.md`, `docs/DECISIONS.md` and `docs/DESIGN.md`. The new wording is not re-read against the F002 closure records.

- **Exception, `docs/V1_SPEC.md` AC-TF63:**
  - "nothing steps, taps or dismisses" is now "nothing steps, selects or taps".
  - An exception sentence follows. A second finger that lands while one finger is dragging a sheet, by its handle or by dragging the content down, ends the drag as if that finger had lifted. The sheet settles to the nearest state and closes if dragged past the threshold.
  - The sentence includes your emulator numbers: about 254 px stayed open and about 514 px closed, as a slow one-finger release does.
- **Exception, `docs/DECISIONS.md` D-74:** the same change, shorter and without the pixel figures. "Nothing steps, selects or taps" is followed by the sheet-drag exception.
- **Nit 2, `docs/V1_SPEC.md` AC-TF63:**
  - The main-window consequence now lists only the header, the panel including task rows, and details subtask rows.
  - The picker month area, chooser week row and whole date calendar moved into the picker sentence. That sentence now also carries "any multi-finger use in a picker window is cancelled, whatever the first finger rests on", which I removed from the end of the row.
- **Nit 3, `docs/DESIGN.md`:** "cancels the whole gesture the same way" now reads "cancels the whole gesture, with or without a swipe". It also says a second finger during a sheet drag ends the drag, and the sheet settles or closes as after a release. I added that so the row doesn't contradict the exception.
- **`docs/ARCHITECTURE.md`:** unchanged, because it never says "nothing dismisses".

**Outcome:** I drafted patches for three files, and no files were edited. I made one choice: I didn't add a "scroll targets the error" clause to DESIGN.md, because its known-limit text never described the scroll target. P-16 is the only file that does.

**1. `docs/DECISIONS.md`, P-16 (line 52)**

Old:
```
and the focus scroll targets the field and its error rather than the label. Task decisions T-09, R1-D1 and R2-1. | This keeps the pinned Cancel and Save the owner asked for. Limit: at 200% text the error does not fit above the pinned row, and a taller keyboard may also prevent the fit. Showing the whole field group would mean unpinning the actions; the owner may revisit this. |
```
New:
```
and the focus scroll targets the field and its error, then the error, rather than the label. Task decisions T-09, R1-D1 and R2-1. | This keeps the pinned Cancel and Save the owner asked for. Verified on a Pixel 8 emulator (Android 16, 2026-12-05): at 200% text in landscape with the keyboard open, Save shows the complete error above the pinned row in Edit and New. About 32 dp of the field stays visible, and its top and label scroll out of view. At default text size the field and error are fully visible in landscape and portrait. Limit (owner decision): at 200% text, if Save is tapped with the keyboard closed and the keyboard opens afterwards, the error can end up behind the pinned row. A taller keyboard was not checked. Showing the whole field group would mean unpinning the actions; the owner may revisit this. |
```

**2. `docs/IMPLEMENTATION_PLAN.md`, the "Remaining." bullet (line 56)**

Old (the tail of the line, starting at "at default text size"):
```
at default text size with a standard docked keyboard the field and its error just fit above the pinned actions (checked on a Pixel 8 emulator), but at 200% text the error does not fit (confirmed on the emulator), and a taller keyboard may also prevent the fit (P-16).
```
New:
```
at default text size with a standard docked keyboard the field and its error are fully visible above the pinned actions, in landscape and portrait. At 200% text in landscape with the keyboard open, Save shows the complete error above the pinned row in Edit and New, with about 32 dp of the field visible (checked on a Pixel 8 emulator). Still limited: at 200% text, when Save is tapped with the keyboard closed and the keyboard opens afterwards, the error can end up behind the pinned row. A taller keyboard was not checked (P-16).
```

**3. `docs/DESIGN.md`, line 5, the last sentence**

Old:
```
At default text size with a standard docked keyboard the field and its error just fit above the pinned actions (checked on a Pixel 8 emulator); at 200% text the error does not fit (confirmed on the emulator), and a taller keyboard may also prevent the fit.
```
New:
```
At default text size with a standard docked keyboard the field and its error are fully visible above the pinned actions. At 200% text in landscape with the keyboard open, Save shows the complete error above the pinned row, with about 32 dp of the field visible and its top and label scrolled out of view (checked on a Pixel 8 emulator). Remaining limit: at 200% text, if Save is tapped with the keyboard closed and the keyboard opens afterwards, the error can end up behind the pinned row. A taller keyboard was not checked.
```

**Files checked, no change needed**
- `README.md` has no matches for "keyboard" or "200%".
- `docs/ARCHITECTURE.md` has no matches.
- `docs/V1_SPEC.md` line 30 and AC-17 say only that the actions stay reachable with the keyboard open. That is still true.
- `docs/DECISIONS.md` D-31 (line 39) and P-13 don't mention the error limit.
- `docs/IMPLEMENTATION_PLAN.md` lines 47 and 55 describe the earlier refinement and the redesign acceptance, not this limit.
- `docs/DESIGN.md` lines 31, 72, 79 and 81 are general rules and are still accurate.

**Gaps**
- I didn't open `.dayflow/p002-evidence/product.diff`. I used the evidence file's description of the change (`TaskEditorScreen.kt`, +21/−9) and your brief for "field and its error, then the error". Confirm that wording against the diff before applying.
- The evidence file says Category and Notes errors were checked in code only. I left that out of the patches because it is not part of the P-16 limit. Add it if you want it stated.
- The evidence says dark theme, 360 dp, split screen and 3-button navigation were not re-run on this change. D-31, DESIGN.md and the implementation plan still say they were accepted earlier, which is still true for the earlier build. No patch is needed, but a reader might assume they were re-run.
- The "Verified" and "Implemented" labels in IMPLEMENTATION_PLAN.md line 55 are unchanged. The new scroll behavior appears in the "Remaining" bullet as a verified measurement and in P-16 as implemented behavior. Say so if you want a separate "Verified (P-16)" bullet.

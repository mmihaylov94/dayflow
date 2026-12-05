# Clarifications

## Q1 — task-row notes indicator (answered)

Asked: 2026-12-05T11:33Z (AskUserQuestion), from planner draft [plans/001-draft.md](plans/001-draft.md) §4.

Question (verbatim): "Dayflow redesign: today, task rows in the weekly list show a small "Notes" label under the title when a task has notes. V1_SPEC allows this indicator, but the approved Iris task row in DESIGN.md lists only the checkbox and the title. Should the redesigned task row keep the notes indicator?"

Options:
1. Keep it (Recommended) — Keep the current behavior, shown as a small line of secondary 14/20 text under the title. Rows with notes are slightly taller than in the reference.
2. Remove it — Match the reference row exactly (checkbox and title only). The list no longer shows which tasks have notes.

User answer (2026-12-05T11:33Z): **Keep it (Recommended)**.

No other material questions were needed.

## Q2 — Personal Development leaf icon (answered)

Asked: 2026-12-05T12:10Z (AskUserQuestion), from implementer report [agents/005-implementer-result.md](agents/005-implementer-result.md) deviation 1.

Question (verbatim): "Dayflow redesign, Personal Development icon: DESIGN.md asks for an outline leaf, but the Material outlined icons bundled with Android Studio have no leaf ('eco'). The implementer stopped rather than invent path data, so the old filled graduation cap is still shown for now. Which icon should Personal Development use?"

Options:
1. Official 'eco' leaf (Recommended) — Copy the outlined 'eco' leaf path verbatim from Google's public material-design-icons repository (Apache 2.0, same license as the other icons). This matches the guide. The P-12 source note gains a second source.
2. Bundled 'spa' — Use the bundled outlined 'spa' icon (a lotus with leaf-like petals; its metadata tags include 'leaf'). The source stays Android Studio-only, but it is not a plain leaf.
3. Bundled 'park' — Use the bundled outlined 'park' icon (a tree). The source stays Android Studio-only, but it reads as nature or a tree rather than a leaf.

User answer: **Official 'eco' leaf (Recommended)**.

Coordinator follow-up fact: the classic Material Icons outlined `eco` is at `src/action/eco/materialiconsoutlined/24px.svg` in google/material-design-icons at commit 10ecc14790612ca8fd164e3f4ffe9c16fc50d5b7 (viewBox 0 0 24 24).

## Q3 — editor field labels (answered)

Asked: 2026-12-05T12:10Z (same batch), from implementer report deviation 3.

Question (verbatim): "Dayflow redesign, editor field labels: DESIGN.md asks for persistent labels above the Title, Category and Notes fields. In the pinned Material3 1.5.0, the 'label above' option exists only on the TextFieldState version of the text field, so the editor currently keeps floating labels. These sit inside the outline and are hidden behind the placeholder in empty Notes. How should this be handled?"

Options:
1. Text label above (Recommended) — Put a visible label above each outlined field and give the field the same accessible name, so TalkBack still announces it. This is a small, local change with no ViewModel change, and the TalkBack pass verifies it.
2. Switch to TextFieldState — Convert the three fields to TextFieldState inside the editor screen and keep it in sync with the existing ViewModel callbacks. This uses the official API but carries more risk to validation, focus and IME behavior.
3. Keep floating labels — Leave the floating labels in place and record 'persistent labels' as an unmet design item. The PR stays in draft until this is resolved later.

User answer: **Text label above (Recommended)**.

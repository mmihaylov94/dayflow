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

## Prompt 002 — no clarification needed (recorded 2026-12-05T14:07Z)

The planner (D020) raised no material questions. The prompt sets the requirements: the complete error is readable immediately, focus stays on the field, and Cancel and Save stay visible. The one visible consequence is that at 200% the top of the field scrolls out of view. That follows from those requirements and the pinned actions, so it goes into P-16 for the owner's existing PR review rather than becoming a question. No user answer was assumed.

## Q4 — keyboard-closed path at 200% (answered)

Asked: 2026-12-05T14:22Z (after the D023 device check), by AskUserQuestion.

Question (verbatim): "Dayflow editor, 200% font, landscape. The minimal fix works in the case you described: Save tapped with the keyboard already open shows the complete "Enter a title." in Edit and New, Title stays focused, and Cancel and Save stay visible. One path still fails at 200%: a fresh New task, Save tapped with the keyboard closed. Save focuses Title, and the keyboard appears about 1–2 s later on this emulator. That shrinks the form, and the error goes behind the row again. It passes at default size, and it also failed at 200% before this task. A timeout-based wait was tried and failed, because keyboard latency varies. How should that path be handled?"

Options:
1. Minimal fix + limit (Recommended) — Keep only the two-step scroll (about 20 lines), which covers your keyboard-open scenario, and drop the timeout wait. Record 'Save with the keyboard closed at 200%: the error may end up behind the row once the keyboard opens' as a verified known limit in P-16 and the PR.
2. Re-show on keyboard resize — Also add a small effect: while the field with an error has focus, re-show its error whenever the keyboard height changes and settles. No timeouts. Side effect: if you scroll away and then open or resize the keyboard, the view jumps back to the error. Needs another implement, verify and review pass.
3. Keep timeout, longer — Raise the keyboard-show timeout from 500 ms to about 2.5 s. It is simple but still depends on latency, and a hardware keyboard delays every validation scroll by 2.5 s.

User answer: **Minimal fix + limit (Recommended)**.

## Q5 — prompt 003 screenshots on the PR (answered)

Asked: 2026-12-05T15:21Z (AskUserQuestion), from planner draft [plans/004-draft.md](plans/004-draft.md) §4 Q1.

Question (verbatim): "Dayflow prompt 003 acceptance: the device run will produce screenshots (Notes and Category errors at 200% landscape with Gboard, before and after each Retry, and an RTL check). Until now, screenshots have stayed in the ignored .dayflow/ folder, so they cannot be seen on PR #17. How should they appear on the PR?"

Options:
1. Commit curated set (Recommended) — Commit about 10–14 PNGs under docs/tasks/2026-12-05-android-redesign/evidence/p003/ and link them from the PR comment. You can view them on GitHub. Adds a few MB of binaries to history.
2. Keep local only — Keep the screenshots in ignored .dayflow/. The PR comment describes them and gives local paths plus measured bounds. The repository stays light, but you can't see the images on GitHub.

User answer (2026-12-05T15:21Z): **Commit curated set (Recommended)**.

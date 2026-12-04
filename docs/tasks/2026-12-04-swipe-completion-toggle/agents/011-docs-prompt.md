Assignment: D011, dayflow-docs-updater, W-docs, new, phase verify (group G6)
READ ONLY: do NOT edit any file in this phase. Return your proposed edits as exact old/new text blocks for each file. The coordinator applies them after the wave joins.
State: FROZEN snapshot, fingerprint a30aea3efc1ed781e716b3c00676759413a42add80d1c4fc0587bd55f2bf17c8. The code diff is in .dayflow/swipe-toggle-001.diff.
Goal: draft the documentation updates that match the implemented behavior.
Read:
- docs/tasks/2026-12-04-swipe-completion-toggle/prompts/001.md (binding)
- plan D002 §8 in agents/002-planner-result.md
- the addendum agents/005-planner-result.md: its §8 replacements, including the mapping table onto P-15 C1–C8 and the A2/A6 rows
- decisions.md K2, K5 and K6. The icon is Material `undo` v13 from the Android Studio bundle, autoMirrored, so P-12 needs no second-source note.
Targets:
- docs/V1_SPEC.md: line ~18, AC-16, line ~51 and AC-09
- docs/DECISIONS.md: D-30, and P-15 C1/C3/C5/C8. Use P-15's own numbering; do not use the plan's C labels.
- docs/ARCHITECTURE.md: lines ~3 and ~55, `toggleCompletionBySwipe` and the deferred Retry
- docs/IMPLEMENTATION_PLAN.md: lines ~3 and 49–52. Mark the deferred Retry as host-tested only.
- README.md: line ~137
Rules:
- Check that each claim matches the actual diff.
- Keep the edits concise, and in the house style of the existing text.
- Do not touch docs/DESIGN.md or CLAUDE.md, unless you find a factual contradiction; report it rather than edit.
- Do not describe the emulator acceptance as done. It has not run yet.
Return: the exact proposed patch blocks, the claims you checked against the code, and any open questions.

# Clarifications

## Q1 — task override limits (answered)

Asked: via AskUserQuestion after plan 001 draft. Answer recorded at: 2026-12-05T06:34:43.659Z (coordinator recording time; the user answered immediately before).

Question (verbatim): "Config contract design: may an explicit task instruction go beyond the shared workflow limits (more than 3 active agents or 2 implementers) or change agent model/effort profiles for that task?"

Options (verbatim labels and descriptions):
1. **Narrow only (Recommended)** — Tasks may only narrow: lower concurrency, local-commit delivery, extra checks. A profile change needs an explicit user instruction and is recorded as a requested override. Raising caps or removing gates requires a reviewed change to shared defaults, not a task override.
2. **Allow recorded raises** — An explicit user instruction may also raise concurrency caps for one task, recorded as an override. More flexible, but can exceed runtime limits and makes runs harder to compare.
3. **No task overrides** — Tasks cannot change concurrency or profiles at all; only branch/base/workflow/delivery narrowing. Simplest, least flexible.

Actual user answer: **"Narrow only (Recommended)"**. Status: answered.

No other material questions were identified; the planner's routine choices are agent decisions (see decisions.md).

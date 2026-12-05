Assignment: D037, dayflow-docs-updater, W-docs, resume, DRAFT (READ ONLY) for prompt 002
Goal and done condition: Return exact proposed patches (old/new text per file) recording prompt 002 (prompts/002.md) as implemented. Do not edit any file in this pass.
Facts to use, without re-deriving:
- Plan 003: agents/030-planner-result.md.
- Dispositions: decisions.md "Prompt 002: plan 003 critique dispositions" (K-1..K-7) and "Prompt 002: implementation deviations".
- Implementer results: agents/033 (recurrence: clearChainFrom, restart, GenerationRange, P-bounded adoption, restated I-1, chainActiveAfter confirmation) and agents/034 (UX: DueTodayToggle with "Show fewer", showsDueLabel, Monday-first picker via the `-u-fw-mon` locale keyword; the headline and date-entry pattern follow the device locale).
- The actual code.
Owner-approved UX (record as approved, owner decision 2026-12-06 in prompts/002.md):
- (a) the collapsible Due today overview;
- (b) no "Due today" subtitle in Due-today overview rows, kept on category rows and Overdue dated labels;
- (c) Monday is the first calendar column in both picker flows, with locale names, headline and entry format kept.
These update DECISIONS P-21 (the overview and date-picker items). Map them to the actual P-21 item numbers and say which remain pending.
Agent default pending owner review: the re-enable confirmation (K-4), added to P-22 and to the pending list.
Recurrence: R-14 is fixed, so remove it from the follow-up lists (ROADMAP and PRODUCT_SPEC, wherever it is listed). Add to P-22 and DATA_MODEL: I-1 (restated), clearChainFrom, the restart keeping the row's own series, floor-free regeneration of the cut range, and P-bounded adoption.
Known limit (K-6): Monday-first is verified only on Android 16 (emulator-5554). API 26–33 is not device-verified.
Status wording: emulator evidence and CI for this round are pending. Write placeholders marked PENDING that the coordinator fills in after the checks; do not claim results.
Files: DESIGN.md, V1_SPEC.md (milestone ACs, IDs checked against the file), DECISIONS.md (P-21, P-22), DATA_MODEL.md, ARCHITECTURE.md (calendar-locale expect/actual, Occurrence.chainActiveAfter), IMPLEMENTATION_PLAN.md, ROADMAP.md, PRODUCT_SPEC.md; README only if counts or commands change (use PENDING for counts).
Rules: describe implemented behaviour only; concise prose; preserve confirmed decisions.
Ownership: READ ONLY in this pass.
Return: the patches per file, plus any fact you could not confirm.

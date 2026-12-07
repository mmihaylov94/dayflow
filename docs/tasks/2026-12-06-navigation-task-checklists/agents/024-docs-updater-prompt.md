Assignment: D024, dayflow-docs-updater, W-docs, resume, document phase, APPLY mode.

Goal and done condition: Apply your D021 draft (agents/021-docs-updater-result.md, sections 1 to 6) to the working tree. Confirm each old_text anchor before replacing it. Then do the DESIGN.md second pass you listed: adaptation items 6 and 7, the trip and shortcut wording in the Lists UI status paragraph, the Lists dialog row, and the "system Back returns to the week" wording in the Inbox/Review/History intro.

Dispositions (reviews/002-verify-wave.md):
- Do NOT add "shopping trips" to the AGENTS.md or CLAUDE.md exclusions (your item 9). Drop those two replacements and keep the rest of each file's patch.
- README "Using the planner" staleness that predates this task: fix only the sentences this task changes.
- P-12 icon count: update it only if you confirm the count in `PlannerIcons.kt`. Otherwise leave it.
- Keep the "Device verification: see the task audit" placeholders. The coordinator fills in observed device results later.
- Keep each file concise. Do not duplicate AC text across DESIGN and V1_SPEC beyond what the draft already does.

State: WRITING in parallel with Implementers A and B, who edit code only. Your files do not overlap with theirs. They are fixing review findings that do not change documented behaviour, except a new short "checklist couldn't load" message in the editor, which you do not need to document.

Ownership: README.md, AGENTS.md, CLAUDE.md, docs/DECISIONS.md, DESIGN.md, V1_SPEC.md, PRODUCT_SPEC.md, DATA_MODEL.md, ARCHITECTURE.md and ROADMAP.md only.

Checks: NO COMMANDS.

Budget: apply first and confirm afterwards. If you run short, report exactly which replacements were applied and which were not.

Return: per file, the replacements you applied and any you skipped, with the reason (anchor not found, or changed), plus the DESIGN second-pass edits.

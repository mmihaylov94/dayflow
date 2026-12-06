Assignment: D023, dayflow-docs-updater, logical worker W-docs, resume (runtime a634a130b617dd1bc), follow-up F001, phase docs (APPLY).

Context: follow-up F001 on PR #19 fixes two reminder defects. Read `docs/tasks/2026-12-06-trial-readiness/follow-ups/F001/plan.md`, `plan-002.md` and `decisions.md`, and the code diff against `d50d6bb` (`git diff`). The changes:
- **F1-1:** the C-5 rule is now "not reopened after the reminder time". A nullable `reopened_at` column is added in schema v4 (`AutoMigration(3,4)`), set only by reopen. An edit or a move after the reminder time no longer drops a late or missed delivery. The "C-5 side effect" you documented for owner review (R1-4) is gone.
- **F1-2:** when a task's reminder changes, its old notification is dismissed. Other tasks' notifications are untouched, and the new alarm delivers once.

Goal and done condition: update the docs you wrote in D015 and D016 so they describe this behaviour.
- **DATA_MODEL:** schema v4, the `reopened_at` column and its rule, and the migration list.
- **V1_SPEC:** AC-49, AC-50 and AC-55 wording where affected, and the trial-readiness status line (schema v4). Leave the test counts alone; I will give you the final count.
- **DECISIONS:** P-24 and the C-5 text. Remove the side effect from the owner-review lists.
- **ARCHITECTURE:** the reminder runtime.
- **README:** schema v3 becomes v4 where stated.
- **ROADMAP and IMPLEMENTATION_PLAN:** only where they say schema v3 or mention the side effect.

Don't claim device results: the coordinator records those separately. Don't touch code, tests or `docs/tasks/`.

Ownership (write): `README.md`, `AGENTS.md`, `CLAUDE.md`, and `docs/ROADMAP.md`, `PRODUCT_SPEC.md`, `V1_SPEC.md`, `DATA_MODEL.md`, `DECISIONS.md`, `DESIGN.md`, `ARCHITECTURE.md`, `IMPLEMENTATION_PLAN.md`.

Checks: grep your files for "side effect", "schema v3" and "updatedAt", and report what remains and why.

Return (≈150 words): the files changed, the result of the grep, and anything left out.

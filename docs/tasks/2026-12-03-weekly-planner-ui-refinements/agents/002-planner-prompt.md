# Brief to dayflow-planner (finalize) — 2026-12-03T15:15Z

Sent as a continuation (SendMessage) to the same planner agent that produced agents/001-planner-result.md,
so it retains its repository reading.

---

Finalize the plan for docs/tasks/2026-12-03-weekly-planner-ui-refinements as revision 002.

Inputs (read them):
- Your draft: plans/001-draft.md (same as your previous report).
- The user's actual answers: clarifications.md batch 1 — C1 inline previous/next arrows; C2 scroll only;
  C3 no Compose UI-test dependency (state tests + emulator); C4 untouched categories follow the default
  rule live.
- decisions.md: U-01..U-06 (user) and A-01..A-12 (agent choices the coordinator accepted from your draft).

Produce a complete, self-contained final plan (not a diff against the draft) with:
1. Goal/exclusions (unchanged unless answers alter them).
2. Acceptance criteria made testable with the answers applied, each marked H (host test), E (emulator) or
   D (docs/diff), and mapped to V1_SPEC where applicable. Make C4 and the reveal/focus rules concrete
   (for example: an untouched category whose last task moves away collapses; a manually collapsed category
   stays collapsed across emissions; "fully visible above the floating button" is the reveal target).
3. Ordered steps with explicit file ownership for ONE implementer (steps 1–6 of your draft), the test
   writer's files, and the docs updater's files. State which existing tests the implementer may minimally
   adapt (only where they encode the superseded category-less Add) versus what the test writer adds.
4. Verification: exact commands (from apps/mobile), the emulator-only install command, and the walkthrough
   with what each step proves; list what state-only tests cannot prove.
5. Remaining risks. Note any new material question only if the answers created one; otherwise say none.

Keep it concise. Do not write files, run commands or spawn agents.

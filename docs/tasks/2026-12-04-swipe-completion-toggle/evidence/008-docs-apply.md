# Evidence 008: docs application (coordinator)

Applied after the read-only wave and emulator acceptance. The base is the D011 draft in [agents/011-docs-result.md](../agents/011-docs-result.md); the modifications below follow K7. The diff covers 5 Markdown files. Comparing manifest 007 with manifest 005 shows only README.md, docs/ARCHITECTURE.md, docs/DECISIONS.md, docs/IMPLEMENTATION_PLAN.md and docs/V1_SPEC.md changed. `node tools/workflow/validate.mjs` passed.

Coordinator modifications to the draft:
1. **ARCHITECTURE.md line 3 and IMPLEMENTATION_PLAN.md line 3.** The draft said "not yet exercised on an emulator". These now state that the toggle was exercised on the emulator, per evidence 006.
2. **ARCHITECTURE.md line 55.** Two additions:
   - The row's return animation runs in its own scope, which is the round-3 fix.
   - The `isBeingDeleted` skip condition, from R3 and K8.
3. **DECISIONS.md P-15 C3.** Adds "or a delete of it started meanwhile" (R3).
4. **IMPLEMENTATION_PLAN.md.** New "Done (swipe toggle)" and "Verified (swipe toggle)" bullets give the actual results: 305 tests (D021) and the emulator results (evidence 006). The draft's line-52 sentence is folded into the verified bullet. The historical deletion record with 292 tests is left unchanged.
5. **README.md line 86.** The last-verified host-test count changes from 292 to 305, from D021.

Draft edits applied unchanged: V1_SPEC lines 18, 50, AC-09 and AC-16; DECISIONS D-30 (both edits) and P-15 C1, C5 and C8; IMPLEMENTATION_PLAN lines 49 and 51; README line 137; ARCHITECTURE line 3 edit 1.

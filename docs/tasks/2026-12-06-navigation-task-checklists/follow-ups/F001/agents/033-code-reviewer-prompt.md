Independent review for follow-up F001 on PR #22, same task. Read only.

Read first:
- follow-ups/F001/prompt.md (the owner's request)
- context.md
- plan.md
- decisions.md (S-F1-1 and S-F1-2)

The snapshot is frozen at follow-ups/F001/evidence/002-freeze-manifest.json, fingerprint 885ed5f4…4a2ac6.

The delta:
- `apps/mobile/composeApp/src/commonMain/kotlin/app/dayflow/data/TaskRepository.kt`. The diff is follow-ups/F001/evidence/002-product.diff.
- The new `apps/mobile/composeApp/src/androidHostTest/kotlin/app/dayflow/data/TaskSplitContentUnitTest.kt`.

RED evidence: follow-ups/F001/evidence/001-red.md. Four tests failed on the unfixed code. One of them, R3d, was expected by the plan to pass; the reason is recorded there. The implementer's focused GREEN run is in agents/031-implementer-a-result.md: 139 tests, 0 failures. The full host check (D032) is still running; I will send you its actual result before you close the gate.

Check:
1. Does the fix fully address the owner's scenario and the reverse case, and does an intentional content change with "This and following" still propagate?
2. Is "content changed" correct for every combination of stored row and draft mode, including:
   - a checklist draft, whose notes are null;
   - legacy rows (v5 to v6 upgrade defaults);
   - a row whose notes equal the series' notes;
   - a split that also changes the due date, reminder or repeat;
   - a split from a completed or adopted occurrence?
3. Any path where the series and its occurrences can still disagree on mode, notes and items:
   - restart, stop and create;
   - adoption (adopted rows keep their own content);
   - `generate` and `prepareOccurrences`.
4. Is the S-F1-2 consequence acceptable as a consistency rule, or is it a regression that the owner's request did not authorize? Give a recommendation.
5. Test quality:
   - Do R1–R4 assert what the owner asked, through the public API, without weak assertions?
   - Is R3c's coverage by the existing test adequate?
   - Is any case missing?
6. Is the KDoc accurate?

Report prioritized findings with file:line evidence and a pass/fail gate recommendation that depends on the D032 result.

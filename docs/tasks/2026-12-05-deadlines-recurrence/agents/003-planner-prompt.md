Assignment: D003, dayflow-planner, W-planner, resume, finalize after critique
Goal and done condition: Produce plan revision 002 (final) incorporating the accepted critique findings. Return only the changed sections in full (3c Schema/Generation/Series operations/Interface/ViewModel/Platform hook, the AC rows that change, section 5 ownership if changed, section 6 tests added), plus a one-paragraph change summary; state that unchanged sections of revision 001 remain in force. Settle the J1 interface signatures precisely so implementer and test writer can work in parallel.
State: branch feat/2026-12-05-deadlines-recurrence at 776bda4; no implementation yet.
Decisions: Owner answers equal your Q1–Q4 recommendations (U-1..U-4 in decisions.md). Critique: agents/002-critic-result.md; dispositions F-1..F-12 in decisions.md (F-1..F-9, F-11 accepted; F-10 accepted as your choice; F-12 deferred to implementer, migration fixture test mandatory).
Delta since your last assignment:
- F-1: on create, one-off->recurring and split, the current row becomes (newSeriesId, occurrence_date = new anchor = its due date); new series generated_through starts at the anchor; "never changes" applies to "This occurrence" edits only.
- F-2: catch-up floor (today-6) only in prepareOccurrences; split regenerates anchor..old generated_through.
- F-3: createTask/editTask do not generate beyond the first occurrence; ViewModel calls prepareOccurrences(today, through) after successful recurring saves.
- F-4: prepare failures caught separately; week/due observation still load; retry on next trigger.
- F-5: series stopped at/before this occurrence: editor shows Repeat None, no scope prompt.
- F-6: make the midnight wait testable; pick pure helper or viewModelScope timer.
- F-7: Robolectric week-placement test across year (anchor Sat 26 Dec 2026 -> week of 28 Dec has exactly one, due 2 Jan 2027) and the DST change.
- F-8: "Saved to…" = saved week differs from browsed week AND (new task OR week changed).
- F-9: single transaction; only series with generated_through < min(through, until_date).
- F-10: choose fake strategy (minimal fake vs shared pure scope-decision helper); ViewModel scope-prompt tests must stay meaningful.
- F-11: no click semantics on the range when on the current week.
Ownership: READ ONLY. Checks: NO COMMANDS. Do not repeat discovery of unchanged files.
Return: outcome, changed sections, settled J1 interface (Kotlin signatures, new types, file ownership for implementer vs test writer), any remaining question (only if material).

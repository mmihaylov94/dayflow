Assignment: D021, dayflow-implementer, W-impl, resume, repair round 2 continued (same round, before the integrated check)
Goal and done condition: Implement decisions.md R-11 (your D019 choice 3): when re-enabling a repeat on an occurrence X of an ended chain (task already had a series; original occurrence date D) with anchor A < D, the new series generates nothing in (A, D): set its generation lower bound to max(A, D − 1 day), mirroring R-3 for split. Choices 1 and 2 are accepted as implemented (decisions.md). Keep R-9 adoption as is.
Ownership: commonMain/**, androidMain/**, schemas/** (no schema change expected), androidApp/**.
Checks: the same compile-only command as D019. No tests.
Return: changed paths, behaviour, compile result and log path.

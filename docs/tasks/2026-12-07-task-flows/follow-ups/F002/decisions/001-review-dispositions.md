# F002 review dispositions (coordinator)

Source: [W-review D046 result](../agents/046-code-reviewer-g1-result.md) on 9f194d0. The G1 fix is judged correct:
one window check for splits, measured from the moved deadline, in the editor, the repository and the fake; nothing
written on refusal; no regression on the other paths. These findings are a new set, so this is their first repair round.

| # | Finding | Disposition |
| --- | --- | --- |
| S1 (minor) | The new `WeeklyPlannerRepositoryIntegrationTest` cases cancel the ViewModel scope without joining it, wait a fixed 300 ms and close the database at once. A stray coroutine can then fail another class's `runTest` (consistent with the one-off "connection pool has been closed" failure in TaskReminderRepositoryTest) | **Accept; fix.** In those tests and `tearDown`, cancel and join the scope before closing the database, and replace the fixed delay with a definite completion signal. Owner: W-test. |
| S2 (nit) | A dated split refusal reads "within 6 days of the due date" while the editor still shows the unmoved deadline (Fri 11 Dec), so the message can look contradictory | **Keep, pending the owner (P-34 item 28).** Your request asked for the window rule, not new copy. Naming the moved deadline, or showing where the row and deadline will move before saving, is a UI change for your decision. Owner: W-docs records the P-34 item. |

## D050 closure review (W-review)

- **S1:** closed, with no assertion weakened.
- **Missing device record:** AC-TF44 cited `evidence/002-device-verification.md` before it existed. It is now written,
  together with `evidence/001-reproduction.md`.
- **Nits, not applied:**
  - "explicit reminder" in AC-TF44 is the request's own wording ("explicitly selected reminder").
  - The V1_SPEC line-127 summary names only the moved deadline. The undated base is stated in D-67 and AC-TF44, so the
    summary line stays short.

# Targeted re-review D018: dispositions

The source is [agents/018-reviewer-result.md](../agents/018-reviewer-result.md). Its gate is clear for content `2210f64d…94cb59`, with no blockers. The coordinator recorded these dispositions on 2026-12-06.

| # | Severity | Finding | Disposition |
| --- | --- | --- | --- |
| A | minor (docs) | AC-75 said every swipe has a path in the row menu, but check-off is done with the checkbox. | **Accept.** I applied the reviewer's exact wording to `docs/V1_SPEC.md` AC-75. |
| B | minor (docs) | D-43 implied that import is List-only. | **Accept.** I removed "import" from the List parenthetical in D-43 and added "'Add from tasks' works on every kind outside a trip." |
| C | nit (docs) | D-46: the item dialog mentions the task only for a linked item. | **Accept.** I added "(for a linked item)". |
| D | nit (tests) | No precondition-drop test covers `scheduleItem`, `runImport`, `addItem` or `addExtra`. | **Defer.** This is optional. The four sites share the pattern that the row-write tests cover, and the reviewer verified each site by reading it. Adding the tests would mean another full build for a nit. It is listed as an open item. |
| E | nit (UX) | The buttons also stay hidden in portrait until Back closes the keyboard. | **Accept as documented.** It is already in P-31 (6), DESIGN and V1_SPEC. I added it to P-31 (11) as a known limitation, together with the landscape row limit (W-6). |

The prose fixes are Markdown only. No Android code, test or build file reads them, so D017's host check stays valid (W-7). The required CI checks run again on the PR head.

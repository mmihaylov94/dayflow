# Code review and device findings: dispositions (repair round 1)

Sources:
- The independent review is D011 (partial, turn limit) continued as D013 (`agents/013-reviewer-result.md`). Its gate is clear, with no blockers.
- Device finding E1 comes from the coordinator's emulator run on emulator-5556 (API 36), on the frozen snapshot `73511121…f5d05f`.

The coordinator recorded these dispositions on 2026-12-06.

| # | Severity | Finding | Disposition | Owner |
| --- | --- | --- | --- | --- |
| E1 | major (device) | In landscape with the keyboard open on the trip's "Add extra" field, the pinned field plus "Change items"/"Finish trip" fill the remaining height. The list and header disappear, and at 200% text the buttons are clipped (`evidence` shots 38, 39). | **Accept.** While the IME is visible, hide the pinned action buttons on the trip (preparing and in progress) and the "Start shopping trip"/"Start checklist" button on the detail. The field stays. | Implementer B (D014) |
| 1 | minor | `ListPersistenceTest` would not catch a regression to two database instances, because there is no live cross-repository emission. | **Accept.** Subscribe before the write and wait for the live emission caused by the other repository, in both directions. | Test writer (D015) |
| 2 | minor | A preparing row's spoken name omits the bought mark. | **Accept.** Append ", bought" (Shopping list) or ", done" (Checklist) when the row is bought. | B, with tests by D015 |
| 3 | nit | Show on "Scheduled in…" while the editor is open switches to the week under the editor. | **Defer.** This is the existing "Saved to {week}" Show behaviour (pre-existing pattern), not new to Lists. It is listed as a limitation. | — |
| 4 | nit | An `IllegalArgumentException` (failed precondition, such as a stale move index) is offered as a retryable `WriteFailed`. | **Accept.** Drop precondition failures without a Retry message; storage re-emits the current state. | B, with tests by D015 |
| 5 | nit | The delete-list text says "Scheduled tasks stay in your planner." for Shopping lists and Checklists, which cannot schedule tasks. | **Accept.** Include the sentence only for kind List, and carry the kind in `DeleteListConfirmation`. | B, with tests by D015 |
| 6 | nit | The `CategoryChooserSheet` title parameter is unused by Lists. | **Reject.** The default "Choose a category" is the correct wording for the schedule flow, and the parameter keeps the sheet reusable at no cost. | — |
| 7 | nit | The schedule sheet can stay busy if `schedule()` returns early while a write is in flight. | **Accept.** Clear the sheet's `isBusy` on that early return. | B, with tests by D015 |

Observed but not changed: at 200% text in portrait, "Change items" wraps to two lines next to "Finish trip". Both stay fully readable and tappable (shot 37). This is recorded as a cosmetic limitation.

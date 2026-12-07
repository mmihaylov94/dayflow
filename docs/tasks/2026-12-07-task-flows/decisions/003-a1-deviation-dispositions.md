# A1 deviation dispositions (coordinator)

Source: `agents/011-implementer-a-result.md`, section "Deviations and interpretations".

| # | Disposition | Reason |
|---|---|---|
| 1 Repeat without a week stays a repository precondition and is also reported by `validateTaskDraft` | Accept | The editor validates first (RepeatNeedsWeek on WEEK), so the throw only guards programming errors. |
| 2 Undated reminder window checked at write time | Accept | S depends on `today`; B2 pre-checks with `seriesStart(...).slot` so users see a field error, not a failed save. |
| 3 Split into an earlier week: F = first slot on or after that week's Monday | Accept | It keeps v6 `aFarPastDueDateCreatesNoRowsBeforeTheOriginalOccurrence` and never generates before P. |
| 4 A split that changes neither schedule, week nor deadline keeps the row on D (v6 R-4) | Accept | It prevents a rename from losing an occurrence. |
| 5 Split with no slot left in D's week keeps the row's old week while its occurrence moves into the next week | **Reject** | A row's occurrence date must fall in its assigned week, or it shows in one week while it belongs to another. Apply the create rule instead: when S falls in a later week, move the row's week by those k whole weeks, and shift its deadline and reminder with it, as `planNewSeries` does. Earlier occurrences (Mon, Wed) are unaffected. |
| 6 Restart and split upper bounds | Accept | — |
| 7 Adoption of a completed row on the anchor | Accept | Same as v6 for WEEKLY. |

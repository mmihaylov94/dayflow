**Verdict: pass, as long as the D032 full host check comes back green.** I have no blocker or should-fix in the code; the one should-fix is about how S-F1-2 is recorded.

I reviewed `002-product.diff` and `TaskSplitContentUnitTest.kt` as they stand in the working tree. The changed lines in `TaskRepository.kt` (581, 671, 990, 998) match the diff.

## Answers to your checks
1. **The owner's scenario, the reverse case and propagation.**
   - **Owner's scenario (R1):** the title change starts the split. `contentChanged` (`TaskRepository.kt:581`) is false: the mode, the null notes and the item structure all match the stored row. So the new piece takes the old series' mode, notes and items (`:670-671` and the copy of the series items). Later occurrences get the new title, Notes mode and "Bring receipts". The edited row keeps its checklist, because only its title and position are rewritten.
   - **Reverse case (R2):** handled the same way.
   - **Intentional content change:** a different mode, different notes or a different structure sets `contentChanged`, and the draft's unit propagates (R3a, R3b, R3d and the existing R3c test).
   - **R3d:** it failed at RED because of the same root cause. Before the fix, a notes change on a Notes occurrence of a Checklist series did not propagate the mode, so the fix repairs that path too.
2. **When "content changed" is true.**
   - **Checklist draft:** `details.notes` is null, because Details validates notes only in Notes mode. The stored row's notes are null as well, so they compare equal.
   - **Legacy and blank notes:** `validateTaskInput` turns blank notes into null and keeps non-blank notes exactly as given, so reading a row and saving it back never looks like a change. A legacy row holding `""` would count as changed and take the draft's unit, which is consistent and harmless.
   - **Row notes equal the series' notes:** the result is the same as before the fix.
   - **Due date, reminder or repeat also changed:** content is decided independently of those fields.
   - **Completed or adopted occurrence:** the same rule applies. Adopted rows keep their own content, because only their series link changes. That is intended history.
3. **Other places where the series and its occurrences could disagree.** I found none.
   - Create, adding a repeat and `restart` all use `newSeries`, whose defaults take the draft's mode, notes and items together (`:990`).
   - Stop and "This occurrence" create no piece.
   - `generate` and `prepareOccurrences` copy the series' notes and mode (`occurrenceRow`, `:1021`) and its items.
   - The only possible leftovers are series pieces written by the buggy split on PR #22 development builds. They fix themselves on the next edit that changes content, and the app isn't live, so no migration is needed. This is an observation only.
4. **S-F1-2.** See finding 1 below.
5. **Test quality.**
   - Every regression goes through `editTask`, `getTask` and `prepare`. The drafts are built from the reread row, as the editor does. Each test checks the edited row, every later row and the stored series row, plus the invariant in the database.
   - **R3c:** the existing test is enough for propagating items (`TaskChecklistRecurrenceTest.kt:242-262`). It doesn't check that notes are null or the invariant, but R3b covers that path.
   - **Missing cases:** see the nits below.
6. **KDoc.**
   - The class header, split step 3 and `newSeries` are accurate.
   - The phrase "always agree" assumes the old piece was itself consistent. That holds for everything except the development-build data mentioned in point 3.

## Findings
**1. Should-fix: record S-F1-2 as a behaviour change pending owner review. This is about how it's recorded, not the code.**
- Since recurrence was introduced (D-36), a split has copied the draft's notes. S-F1-2 changes that, which goes beyond the owner's literal request.
- It is defensible as the "consistent" rule the owner asked for. It gives notes the same rule that items already follow under AC-89, which is tested by `aSplitAfterADueDateOnlyChangeKeepsTheOldTemplate` (`TaskChecklistRecurrenceTest.kt:265-291`).
- **Recommendation:** accept it. Mark S-F1-2 "pending owner review" in DECISIONS.
- AC-89 in `V1_SPEC.md:232` currently speaks only of "the old template's items". Extend that sentence to cover mode and notes.
- Name the consequence in the outcome report.
- If the owner rejects it, there is a fallback: when both the draft and the old series are in Notes mode, take the draft's notes and otherwise keep the one-unit rule. That still fixes R1 and R2, but it leaves notes and items on different rules.

**2. Optional nit (`TaskSplitContentUnitTest.kt`, lines 134, 167, 196, 229, 262 and 289).** `later.size >= 3` is weak. The fixture should produce exactly 18 Dec, 25 Dec, 1 Jan and 8 Jan. Assert `later.map { it.dueDate }` against that list, so the split's own regeneration and the later `prepareOccurrences` are each pinned to specific dates.

**3. Optional nit (missing combinations).** The rule doesn't depend on these, but you could add the owner's scenario combined with a due-date change (a new anchor), or started from a completed occurrence.

**4. Optional nit (`TaskRepository.kt`, around 301-303, outside the delta).** The `editTask` KDoc lists the series-wide fields as "title, category, notes, due date, reminder and repeat". It leaves out the content mode and checklist structure, which `changesSeries` counts.

The gate depends on D032. If it passes with 0 failures on the frozen fingerprint `885ed5f4…4a2ac6`, I recommend passing the code gate, with finding 1 handled in the docs and outcome. If any test fails, or the content changed during the run, the gate stays closed.

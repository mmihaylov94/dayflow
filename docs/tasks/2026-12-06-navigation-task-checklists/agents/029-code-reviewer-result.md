**Docs verdict: fix needed.** Both of your prose fixes are confirmed. I found four material inaccuracies, all small, plus two optional nits.

## Prose fixes
- **README:181 and :184: confirmed.** Both new device classes are listed. The 2026-12-07 counts (Navigation 6, Header 3, CompactRow 4, MondayFirst 5, on API 26 and API 36) match the table in `evidence/007-device-acceptance.md`. The line also says the other classes were not re-run.
- **D-55 wording: confirmed.** "only when no conflicting task belongs to a series" now appears in `DECISIONS.md:63`, `DESIGN.md:76` and `V1_SPEC.md:242`. It matches `MoveConflict.canClear` (`occurrence != null`).

## Should-fix findings

**1. `docs/DESIGN.md:149` claims a device check that didn't happen.** The rewrite says the bottom bar and Profile menu were checked "on the API 26 and API 36 emulators on 2026-12-06". The trial-readiness pass on that date checked the shortcut row; the bar and menu didn't exist until this task. Replace the start of item 6 with:
> 6. Trial readiness: check the shortcut row (since replaced by the bottom bar and Profile menu, D-49; see item 8), Inbox, Review (select, move, snackbar), History, …

Leave the rest of the item unchanged.

**2. `docs/ARCHITECTURE.md:3` lists removed behaviour as implemented.** It says "Lists (standalone lists, shopping lists and checklists with reusable trips; schema v5, `AutoMigration(4, 5)`) are implemented". Trips and the Shopping kind were removed in v6 (D-51), and README, CLAUDE.md and ROADMAP say so. Replace that sentence with:
> Lists (standalone lists and checklists; schema v5, `AutoMigration(4, 5)`) are implemented as an owner-approved pre-trial addition (D-42 to D-48); in v6 the Shopping kind became Checklist templates and trips were removed (D-51). Their verification is recorded in the task audit `docs/tasks/2026-12-06-lists-checklists/`.

**3. `docs/DATA_MODEL.md:124` (Move) is missing the C-4 review mark and misstates the choice contract.**
- The text cites C-4 without "pending owner review".
- It implies a choice only applies to a row that conflicts. The repository applies a choice to every row the move changes, and an out-of-week `SetTo` on a row that already fits is a conflict (`TaskRepository.kt:369-404`, tested by `aDateChoiceAppliesToARowThatAlreadyFitsAndShiftsItsReminder` and `aDateChoiceOutsideTheWeekConflictsEvenForARowThatAlreadyFits`).

Replace the second to fourth sentences with:
> A row whose due date would fall outside the destination week needs a choice: a date in that week (the reminder shifts by the same number of days at the same time of day; task decision C-4, pending owner review) or clearing the deadline (not for a series row). A choice given for any moving row is applied, even when its deadline already fits. A missing choice for a conflicting row, a date outside the week or Clear on a series row writes nothing and returns those rows.

**4. `docs/DATA_MODEL.md:81` (Ticks) is ambiguous about which reopen unticks items.** "A reopen unticks the flagged items" reads as if it also covers the reopen caused by unticking an item. In code, that path clears every flag first (`planTick`), so the other ticks stay. That is I2 and `unTickingAnItemOfACompletedTaskReopensItAndClearsEveryFlag`. Replace the third sentence with:
> A manual complete ticks and flags every outstanding item, and a manual reopen unticks the flagged items and clears every flag; unticking an item of a completed task reopens it and clears every flag without unticking the other items.

## Optional nits
- **`docs/ARCHITECTURE.md:51`:** "`TaskOperations` is unchanged." now contradicts lines 41-42, which list the v6 checklist methods. Suggested text: "Lists add no `TaskOperations` method." Line 75's list of `TaskOperations` methods also leaves out the checklist methods.
- **`docs/DESIGN.md:151`:** like finding 1, the Lists item now names "the Profile menu entry" and "a Checklist template". The 2026-12-06 Lists audit checked the chip entry and the former kinds. Suggested opening: "check the Lists entry (now in the Profile menu, D-49), …"

## Checked against the code and the device record, no issues
- **V1_SPEC AC-78 to AC-109:** the strings match `PlannerText` (the conflict sentence, the bulk text, "Use the same weekday in {range}", the U-2 questions, the I3 and I5 notices) and `ListsText` (the AC-103 report). The status line marks P-33, C-1 and C-4 pending; AC-101 and AC-109 carry the marks; the release boundary lists them as remaining.
- **DECISIONS:** D-49 to D-58, P-32 and P-33 are accurate, with C-1, C-4 and P-33 marked pending and C-2 open to review.
- **DESIGN:** lines 13-76 match the code. The component names in ARCHITECTURE (`MoveChooser`, `MoveConflictDialog`, `ProfileMenuButton`, `ContentModeChoice`) exist.
- **DATA_MODEL:** the v6 tables, the 5→6 migration with C-1 marked pending, C-2, the trip retention and `deleteList` match the code.
- **PRODUCT_SPEC FR-10 and FR-18 to FR-23, ROADMAP v1.1, and AGENTS.md:11:** consistent with the code and with each other.
- **Device verification claims:** apart from finding 1, none is made outside the task audit.

## Files covered
- `README.md` (181-184)
- `AGENTS.md` (11)
- `docs/V1_SPEC.md` (210-258)
- `docs/DECISIONS.md` (57-66, 95-96; grep for 63 and 89)
- `docs/DESIGN.md` (5-92, 147-153)
- `docs/DATA_MODEL.md` (1-144)
- `docs/ARCHITECTURE.md` (3, 33-88)
- `docs/PRODUCT_SPEC.md` (28-58)
- `docs/ROADMAP.md` (6-27)
- `docs/tasks/2026-12-06-navigation-task-checklists/evidence/{007-device-acceptance.md (grep), 010-prose-delta.json}`
- Code cross-checks: `PlannerText.kt`, `DeadlineConflictDialog.kt`, `ProfileMenu.kt` and `ChecklistEditorSection.kt` (greps)

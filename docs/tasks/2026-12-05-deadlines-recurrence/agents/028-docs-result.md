I applied the D014 patches, corrected for the later facts, to all 11 assigned files. I ran no commands, wrote no code and left the task-record files alone.

**Files changed** (under `c:\Users\mmiha\Programming\Dayflow\`)
- `docs\ROADMAP.md`
- `docs\PRODUCT_SPEC.md`
- `docs\V1_SPEC.md`
- `docs\DECISIONS.md`
- `docs\DATA_MODEL.md`
- `docs\ARCHITECTURE.md`
- `docs\DESIGN.md`
- `docs\IMPLEMENTATION_PLAN.md`
- `AGENTS.md`
- `CLAUDE.md`
- `README.md`

**Summary per file**
- **ROADMAP.md:** adds the "v1.1: Trial readiness" row. v2 keeps only day assignment and backup/restore. Recurrence and the reminder leave v3. The one-week trial follows the milestone.
- **PRODUCT_SPEC.md:** adds FR-09 to FR-12, the v1 versus v1.1 boundary and the follow-up list, including R-14 as a known follow-up.
- **V1_SPEC.md:**
  - Adds a "Milestone 1.1" section with AC-18 to AC-31.
  - The status paragraph cites 598 host tests and lists the emulator scenarios that passed. Spoken TalkBack is marked not checked, and the seven UI choices are marked pending owner review.
  - AC-28 now covers later pieces of a split chain.
  - Annotates the superseded v1 lines: header, "This week", AC-02, in-category order, editor field order, trash position and the spoken heading.
- **DECISIONS.md:**
  - Adds D-32 to D-36 as confirmed. The reason column cites the emulator evidence.
  - Adds P-17 (AutoMigration worded as in R-5, with identity hash `00082b74…7168`), P-18 (the 7-day and 366-day constants), P-19 (C-4 to C-10, R-4, R-6), P-20 (date changes and keeping the list at the top), P-21 (the seven UI choices, marked implementation defaults pending owner review) and a new P-22.
  - P-22 covers series chains: `chain_id`, `start_date`, chain position, the active-piece chain end, adoption rules and R-14.
  - Annotates D-15, D-30, D-31, P-13 and P-15 C7. P-12 now says 15 icons and adds the `today` icon.
- **DATA_MODEL.md:**
  - Schema v2 and the new `tasks` columns and indexes.
  - A "Task series" section with `chain_id`, `start_date`, the chain and position definitions, generation and a series-operations table. The table covers split, stop, delete and re-enable, regeneration after max(anchor, position − 1 day), conditional adoption of completed rows, and R-6 and R-14.
  - The migration policy, with the 2.json hash.
  - The "no recurrence fields" line is removed.
- **ARCHITECTURE.md:** interface additions, the overview rows, `KeepAtTopEffect`, editor scope helpers, the generation trigger and date-change hook, the `App` slot, the AutoMigration note and the source layout line.
- **DESIGN.md:** a milestone status paragraph, the compact header row, the overview row, the due label and the editor rows. It also covers the scope dialogs, the typography change, the `headerSecondary` token kept unused and a design check 5 marked done on the emulator. The seven choices stay labelled implementation defaults pending owner review.
- **IMPLEMENTATION_PLAN.md:** a new section 3b and the migration-test note. The section lists the verified host and emulator results, the not-verified items and a rollback note.
- **AGENTS.md and CLAUDE.md:** scope and summary now include the milestone, still with no daily or Today screen, networking or accounts.
- **README.md:**
  - The test count is now 598 host tests across 39 suites, 0 failures, 0 skipped.
  - Lint is 0 errors with the two expected warnings, OldTargetApi and MissingApplicationIcon.
  - Adds `HeaderSemanticsAcceptanceTest` to the device harness classes, with 3 of 3 on the emulator.

**Facts I could not confirm**
- **Count source:** the 598 host tests and lint warning names come from your brief and the D026 result. I did not see the lint XML, and the warning names are from your brief.
- **Emulator model:** the evidence says only "Android 16 userdebug", so I wrote "Android 16 emulator" and did not call it a Pixel. The README's older text says Pixel 8.
- **CI:** I wrote that CI for the PR head is not verified. I have no record of a CI run.
- **R-13 scroll fix:** the emulator pass 3 shows the overview staying at the top, but there is no host test for it, since the implementer says it has no host seam.
- **Due label placement:** "under the title" is inferred from the screen code.
- **Date-picker note in P-21:** the locale note (Sunday-first, "Dec 5, 2026") comes from the emulator observations, not from code.
- **Chain wording:** the P-22 and DATA_MODEL chain text follows the C-13 and R-7 to R-12 dispositions and the implementer results. I did not re-read `TaskRepository.kt`, so subtle details such as tie-breaking in the chain end are not documented.

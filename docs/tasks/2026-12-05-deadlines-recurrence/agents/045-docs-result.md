I applied the D037 draft with the seven corrections to all eight owned files. No `PENDING` placeholder remains in `docs/*.md` or `README.md` (confirmed by search). I ran no commands and touched no code or task records.

**Files changed** (all under `c:\Users\mmiha\Programming\Dayflow\`)
- `docs\DECISIONS.md`
- `docs\DATA_MODEL.md`
- `docs\ARCHITECTURE.md`
- `docs\DESIGN.md`
- `docs\V1_SPEC.md`
- `docs\IMPLEMENTATION_PLAN.md`
- `docs\PRODUCT_SPEC.md`
- `README.md`

**What changed, by correction**
- **V-1 (stray-row adoption):** the P-22 sentence and the DATA_MODEL split and re-enable rows now say adoption candidates are completed rows, or unfinished rows dated after their own series' last date, on or after P. A candidate moves only if it is after the new anchor, on the new grid and within the new piece's end, one row per date with a completed row first, keeping id, edits and completion. A stray row on a date already taken stays in its old series (same class as R-6), and off-grid stray rows stay with nothing generated on them.
- **V-2 (scroll):** DESIGN and ARCHITECTURE say that after "Show fewer" the heading, the three preview rows and the toggle are brought into view together. The toggle is scrolled to the top if they do not fit, and nothing scrolls if the toggle is already fully visible.
- **Counts:**
  - P-22, IMPLEMENTATION_PLAN and README now give 635 host tests across 41 suites, with 0 failures and 0 skipped.
  - `TaskSeriesChainTest` has 50 tests and `RecurrenceReviewRegressionTest` 2.
  - Lint shows 0 errors and 2 warnings (OldTargetApi, MissingApplicationIcon), and the schema hash is unchanged.
  - README says "verified on the prompt 002 snapshot".
- **Emulator evidence:** the P-21 reason column, the DESIGN status, ARCHITECTURE, V1_SPEC and IMPLEMENTATION_PLAN cite `evidence/011-p002-emulator.md`. The IMPLEMENTATION_PLAN and DESIGN entries list what passed, and they and V1_SPEC list what was not run on the device: the 200%-text second scroll, the two bug sequences (host tests only) and API 26–33.
- **CI:** no result is claimed. ARCHITECTURE and V1_SPEC say it is recorded on the pull request, and "CI for the pull request head" stays under Not verified in IMPLEMENTATION_PLAN.
- **K-1 against `TaskRepository.restart`:** it matches the draft's idea. The row's own series is kept and never generates at or after P. Other active pieces are cleared from P, and the row moves to a new piece starting at P, anchored at the new due date, with no end. The wording is in P-22 and the DATA_MODEL re-enable row. The K-4 confirmation keeps its "agent default pending owner review" label.
- **TalkBack:** deferred wherever it is mentioned.

**Deviations from the D037 draft**
- I took the D037 text from the files as they stand, not from the draft. I dropped the draft's "R-14 follow-up" sentences, so PRODUCT_SPEC no longer lists R-14 and IMPLEMENTATION_PLAN no longer mentions it.
- The P-21 reason column also records the approved items, the emulator results, the K-6 limit and the 200%-text gap.
- V1_SPEC additions beyond the draft: AC-32 gives the US and UK entry formats, and AC-33 covers history preservation. AC-23 and AC-30 were extended.

**What I could not confirm**
- **V-1 test coverage:** I took the V-1 behaviour from the code (`findAdoptableInChainFrom`, `adoptFromChain`) and from your brief, not from the tests. I do not know which test covers stray-row adoption.
- **ROADMAP.md:** I made no change. It is outside this assignment's ownership list and never mentioned R-14.
- **Split and re-enable sharing `adoptFromChain`:** I took this from the implementer result and your brief. The code comments I read describe it for `restart`.
- **Landscape picker:** the evidence file's note that the Material picker scrolls its grid under the weekday header is not in the docs.

I applied the D054 draft with your three changes. All 15 edits matched on the first try, so no old string failed.

**Files changed** (all under `c:\Users\mmiha\Programming\Dayflow\`)
- `README.md`: the host-test count is now 636 tests across 41 suites on the prompt 003 snapshot, `MondayFirstDatePickerAcceptanceTest` is added to the device-test classes, and the verified line says it passed on API 26, 32 and 36 on 2026-12-06, with CI not running it.
- `docs\DECISIONS.md`: P-21 item (4) names `fw=mon` and `rg=gbzzzz`, and the K-6 limit is replaced with "K-6 resolved (prompt 003)".
- `docs\DESIGN.md`: the status paragraph and check 5 now say the calendar was verified on API 26, 32 and 36 on 2026-12-06. API 27–31 and the 200%-text second scroll stay listed as not run.
- `docs\V1_SPEC.md`: the status paragraph and AC-32 now say API 26 and later.
- `docs\ARCHITECTURE.md`: the status line says 636 tests, and the picker-locale bullet covers both keywords, the `rg` host divergence and the API 26, 32 and 36 coverage.
- `docs\IMPLEMENTATION_PLAN.md`: a new prompt 003 bullet. It uses your API 32 manual-acceptance text and links `docs/tasks/2026-12-05-deadlines-recurrence/evidence/p003/019-api32-manual-acceptance.md` in backticks, like the neighbouring bullets. "Not verified" now reads "Monday-first on API 27–31 (expected to match API 26 and 32, not run)".

**Deviations and what I could not confirm**
- **PENDING placeholder:** the draft's "PENDING: evidence/019" is gone. No PENDING remains in the files I touched.
- **Evidence file name:** the link uses `019-api32-manual-acceptance.md`, which I took from your brief. I did not open it, so I did not check that the file exists or that the results match your wording.
- **Dated 2026-12-06:** DECISIONS, DESIGN, V1_SPEC, README and the plan bullet heading, as you asked.
- **Left alone:** the earlier prompt 002 entries and the IMPLEMENTATION_PLAN status line.

Assignment: D054, dayflow-docs-updater, W-docs, resume, DRAFT (prompt 003). READ ONLY: return exact old/new patches and do not edit.
Goal and done condition: draft the documentation changes for the prompt 003 fix. The Monday-first picker now works on API 26–32 as well, so the K-6 limitation is resolved.
Facts:
- **Fix:** `mondayFirstLocale` adds the Unicode keywords `fw=mon` and `rg=gbzzzz` on every API level, for the picker locale only. API 26–32 `WeekFields` read the week data by region and ignore `fw`, but honour `rg`; API 33+ honour `fw`.
- **Measured on API 26, 32 and 36** (evidence/p003/014, 016): Monday first, with patterns, names, header, digits and chronology unchanged across 8 locales.
- **Device regression** `MondayFirstDatePickerAcceptanceTest` (4 tests: deadline and repeat-start × en-US and en-GB):
  - it was RED on API 32 before the fix;
  - after the fix it is GREEN on API 26 (one first-run timeout, then two clean reruns), API 32 and API 36;
  - CI does not run it.
- **Host tests:** 636 host tests across 41 suites.
- **Host divergence (Q-6):** the host JDK applies `rg` to date patterns but Android does not, so the format proof is the device test.
- **API 27–31:** expected to behave the same, not run.
- **Manual emulator acceptance on API 32:** in progress; leave a single "PENDING: evidence/019" placeholder for its link.
Files to cover:
- DECISIONS P-21 item (c) and its reason column (replace the K-6 limit);
- DESIGN status and check 5;
- V1_SPEC status and AC-32 ("Android 8.0 (API 26) and later");
- ARCHITECTURE's picker-locale bullet;
- IMPLEMENTATION_PLAN's prompt 002 and "Not verified" bullets;
- README's host-test count, and its device-test list if it names test classes.
Do not claim a CI result.
Return the patches, plus anything you could not confirm.

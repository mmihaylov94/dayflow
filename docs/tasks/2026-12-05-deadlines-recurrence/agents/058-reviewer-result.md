**Gate verdict:** closed for snapshot 021 (`cbe209e6…16cd`). No blocking findings in the reviewed scope.

## Evidence
1. **Manual acceptance on API 32 passes** (`evidence/p003/019-api32-manual-acceptance.md`). The run used the real system locale.
   - Screenshot 30 (en-US deadline) and 33 (en-US repeat start) show Monday first and Tue 1 Dec in the second column.
   - Screenshot 38 (en-GB deadline) shows `11/12/2026` with the headline "11 Dec 2026".
   - The table records `12/11/2026` and "Date, MM/DD/YYYY" for en-US, the en-GB equivalents, "Due Fri 11 Dec" after Save, and Dec 11 selected with the same entry text on reopen. This holds for all four combinations of locale and flow.
   - `persist.sys.locale` ended as `en-US` instead of empty. That gives the same effective locale and was recorded, on a task emulator with no owner data, so it's acceptable.
   - The run used the snapshot 018 APK. Since then only comments and prose changed, so the result carries over to 021.
2. **R3-1 and R3-2 are fixed.**
   - `TaskEditorScreen.kt:775` now reads "on API 26 and later (verified on API 26, 32 and 36)".
   - `CalendarLocale.android.kt:22-26` now says "API 36 honours `fw`" and that 33–35 rely on `rg`.
   - The `MondayFirstLocaleTest` class comment now names `rg`, Q-6 and the device test as the format proof.
   - The `mondayFirstLocale` body is unchanged: still the snapshot 018 builder.
3. **R3-3** is deferred as a follow-up. Acceptable: it's test robustness only, and the product proof stands.
4. **Retained checks are valid.** The delta is comments and prose only. D057's compile plus `MondayFirstLocaleTest` (8/8) covers it, so the full 636-test build and lint from D052 still apply.

## Non-blocking finding: docs leave API 33–35 out of the not-run lists
- **Where:** `docs/DESIGN.md:7` and `:87`, `docs/V1_SPEC.md:82`, `docs/IMPLEMENTATION_PLAN.md:71`. Each says only "API 27–31 … not run". `V1_SPEC.md:82` also states "works on Android 8.0 (API 26) and later" as a fact.
- **Why it matters:** API 33–35 weren't run either. A reader could take the omission to mean 33–35 were verified. DECISIONS P-21 and ARCHITECTURE are accurate.
- **Fix:** prose only, in those four places.
  - Change "API 27–31" to "API 27–31 and 33–35".
  - In `V1_SPEC.md:82`, write "is expected to work on API 26 and later (verified on API 26, 32 and 36)".
  - No checks need re-running.

## Remaining gaps
- The three required CI checks on the final PR head.
- API 27–31 and 33–35 and non-emulator ICU data aren't device-verified; report them as limits.
- Spoken TalkBack is deferred.

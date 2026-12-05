**Outcome (D042, c535a9d6):** There are no blocking findings in the reviewed scope.

1. **The prose fixes are accurate and complete for findings 2–5.** I checked `.dayflow/p003-prose-delta-full.patch`:
   - **Finding 2:** the Category caveat with "see P-16" is now in D-31, `IMPLEMENTATION_PLAN.md` (D-31 bullet) and `README.md:5`.
   - **Finding 3:** the README has three device-test-only version rows, and the `build` comment now mentions the device-test APK.
   - **Finding 4:** the README says the right-to-left check was done by hand on the production app, and the dex claim now says "checked on the debug APK".
   - **Finding 5:** P-16 now uses the suggested wording.
2. **D040 still holds for c535a9d6.** The delta changes only README.md, DECISIONS.md and IMPLEMENTATION_PLAN.md, and no build, test or tooling step reads those files. I did not run the fingerprint compare myself; the file list comes from your compare.
3. **Remaining nit (audit only):** in `evidence/015-p003-final-checks.md:65`, the row ends "so partly visible" and bases that on the field node's bounds. It should carry the P3-16 qualifier: the node includes the error, and the partial visibility of the field box rests on the screenshot.

**Gate verdict:** closed for the code and docs at c535a9d6, based on D040 (build 156/156, 326 tests with 0 failures, schema clean, dex clean, device R 6/6 and V 2/2 on the same fingerprint). Still outside this gate:
- CI on the pushed head.
- Your manual spoken TalkBack check.
- The P3-16 wording in evidence 012 and on the PR, which I have not seen.

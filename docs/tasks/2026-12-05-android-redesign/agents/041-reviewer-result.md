**Outcome (D041, delta 71637bfb → 52949338):** I found no must-fix problems in the repair or the docs patch. The repairs close all the D037 findings I raised. TalkBack is still marked outstanding everywhere I looked, and none of the docs I read claims something that did not run. There are three should-fix items: one test assertion that passes by construction, and two docs gaps. The gate stays open until the D040 results arrive.

**Earlier findings, now resolved**
- **Off-screen banner (P3-10):** recorded as an owner open item in `IMPLEMENTATION_PLAN.md:56`. It says "can", which matches the intermittent log.
- **Keyboard-closed bound (P3-11):** `bottomLimitPx()` (`AcceptanceSupport.kt:85-89`) now uses the larger of the keyboard and navigation-bar bottom insets, and `EditorValidationAcceptanceTest.kt:139` checks against it. The new limit is 1017, and Save's bottom is at 1017, so it passes exactly at the limit.
- **Cleanup items (P3-13):** the keyboard-closed wait never fails the test (`awaitImeHidden` at `:95-106` only records the result). The host-activity KDoc now lists the fidelity differences, the KDoc gives the `ime set` precondition, and `Measured` is trimmed. All are accurate.
- **Retry bounds before the scroll:** logged, never asserted, and the comments say so (`RetryAcceptanceTest.kt:112-114`, `:164-166`, `:210-212`).

## Findings on the delta

1. **Should-fix: P3-12's new check passes automatically whenever the error is visible.**
   - `EditorValidationAcceptanceTest.kt:141-146` asserts that the Category field's visible height is above 0. But the `hintText` semantics sit on the `OutlinedTextField` modifier, and that node includes the supporting (error) text (`TaskEditorScreen.kt:539-548`).
   - D039's numbers confirm it: the field node shows at 74–254, and the error at 170–254 ends at the same pixel.
   - Line 131 already asserts that the error is fully visible, so the new check always passes. It does not show that any of the field box is visible.
   - The box's partial visibility (about 74–155 px) is real, but the evidence for it is the screenshot and the logged bounds, not this check.
   - **Smallest fix:** in evidence 012 and the PR, describe it as "the field node, which includes its error, is not empty". The box itself is shown by the screenshot.
   - **Stronger alternative:** require at least about 8 dp of the node to be visible above the error, i.e. `errorBounds.top - max(clipped.top, lowerBound) >= 8 dp`. This needs another V run.

2. **Should-fix (docs): the Category keyboard caveat is missing in two places.**
   - D-31 (`DECISIONS.md:39`) and `IMPLEMENTATION_PLAN.md:55` say the Notes and Category validation errors were "verified … with Gboard" and give no caveat. `README.md:5` is similar.
   - P3-5 requires the Category keyboard state to be presented as an interpretation for the owner, not a pass. P-16, `DESIGN.md:5` and `README.md:175` already carry that caveat.
   - **Fix:** in all three places, add "(for Category, Gboard closes when focus moves to the read-only field; see P-16)".

3. **Should-fix (docs): the README's pinned-versions table is missing the new test dependencies.**
   - The table at `README.md:110-126` omits `androidx.test:runner` 1.7.0, `androidx.test.ext:junit` 1.3.0 and `org.jetbrains.compose.ui:ui-test-junit4` 1.13.0.
   - The table already lists other test-only dependencies (Robolectric, `androidx.test:core`). `libs.versions.toml:1` sends readers to the README for compatibility notes, and plan step 7 asked for them.
   - **Fix:** add three test-only rows. Also, the `build` comment at `README.md:85` should mention that it compiles the device-test APK.

4. **Nit (docs): two README statements say slightly more than the evidence.**
   - `README.md:5` puts the right-to-left check under "see Device acceptance harness". That check was done by hand with the production debug APK (P3-9), not by the harness.
   - `README.md:163` says "Nothing from it is in the debug or release APK", but only the debug APK was checked (P3-8, evidence 013). Add "(checked on the debug APK)".

5. **Nit (docs): P-16 wording.** `DECISIONS.md:52` says "focus, the complete error, Cancel and Save are reachable". Suggested: "focus moves to Notes, the complete error is visible, and Cancel and Save are reachable with real taps".

6. **Nit (test): a logging step can fail a Retry test.** `logBannerBeforeScroll` (`AcceptanceSupport.kt:188-192`) only records positions, but its `awaitImeSettled` throws after 5 s. A keyboard that keeps moving would fail a Retry test for a reason unrelated to Retry. This is acceptable, because the result would be a visible failure, not a false pass.

## Docs scope and evidence

- I reviewed the resulting text of these sections, not the diff hunks, because I couldn't run `git diff`:
  - `README.md` lines 1–180
  - D-31, P-15 and P-16 in `DECISIONS.md`
  - `DESIGN.md:5`
  - `IMPLEMENTATION_PLAN.md` lines 3, 48, 52, 55 and 56
  - `CI.md:29-32` and `ARCHITECTURE.md:75`
- A search for the old stale claims ("no UI-test dependency", "Retry on a device … outstanding") found nothing left.
- **Line endings:** the coordinator converted the docs to CRLF. Please confirm that `git diff --stat` does not show whole-file churn from that.
- **Workflow tooling:** nothing in `tools/workflow` reads these docs, so this docs-only change doesn't need extra tooling checks. CI will run them on push anyway.

## Gate status

Pending:
- **D040:** the full build and the R/V device rerun on 52949338 (P3-15). The docs' "six Retry and two validation tests passed" depends on this result.
- **CI** on the pushed head.
- **Spoken TalkBack:** waiting for your manual result.

D036 (`--rerun-tasks` on 71637bfb: 326 tests, 0 failures, schema clean, dex clean) is valid for that snapshot only. P3-15 correctly does not reuse it for 52949338.

## Next action

The coordinator decides on findings 1–3:
- **Finding 1:** fixing the evidence wording needs no rerun. A stronger assertion needs one more V run.
- **Findings 2 and 3:** prose-only edits to docs that no check reads, so D040 stays valid if the manifest delta shows only those files.

Once D040 arrives, I'll check its results and do a targeted review of any further changes.

# D004 — resume of W-implementer (kordrun:implementer), repair round 1

The independent review approved your change with one should-fix and three nits; the coordinator accepted them as listed
in docs/tasks/2026-12-09-pilot-new-profile-version/decisions/002-review-dispositions.md (read it; the review itself is
agents/003-reviewer-result.md). Make exactly these edits:

1. `docs/V1_SPEC.md` (~line 258): the "Status: implemented (D-59 to D-74, …)" line covers D-75 too.
2. `docs/DESIGN.md`: refresh the "Status as of …" date (~line 7) to 9 December 2026 and add one sentence in the
   implementation-status text saying the Profile version caption (D-75) is implemented and was checked on an emulator
   (do not name the task path or a serial).
3. `apps/mobile/composeApp/src/commonTest/kotlin/app/dayflow/planner/ProfileVersionCaptionTest.kt`: replace
   `theCaptionDiffersFromEveryProfileRowLabel` with a test that pins "not trimmed or rewritten" (for example
   `versionCaption(" 1.0 ")` == `"Version  1.0 "` and `versionCaption("")` == `"Version "`).
4. `docs/DECISIONS.md` D-75: add the task audit link in the reason column in the same style as D-70/D-74 (relative link to
   `tasks/2026-12-09-pilot-new-profile-version/`). Keep it in Confirmed.

Keep CRLF line endings as in the checkout. No other changes; do not edit docs/tasks/ otherwise; do not commit.
Run only the scoped host test: from `apps/mobile`, `./gradlew.bat :composeApp:testAndroidHostTest --tests "app.dayflow.planner.ProfileVersionCaptionTest"`.
Report changed files, the check and its outcome.

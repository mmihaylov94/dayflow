Assignment: D015, dayflow-docs-updater, logical worker W-docs, resume (runtime a634a130b617dd1bc), phase documentation, APPLY mode.

Goal and done condition: apply your D010 patch (agents/010-docs-result.md) to the repository documents, corrected by everything that happened since. Every `[host check: pending]` and `[device: pending]` marker is replaced by the verified result or by an explicit "not checked on a device" statement. No marker remains. Each document is internally consistent and describes the code as it is now.

Verified results to use:
- **Host check 003** (evidence/003-host-check.md): content `0354f278…`, `checkSharedSources build assembleAndroidDeviceTest --rerun-tasks` exit 0; 60 suites, 930 tests, 0 failures; lint 0 errors, 3 warnings (`OldTargetApi`, `VectorPath` and `VectorRaster` on the supplied splash mark). `MissingApplicationIcon` and `UseKtx` are gone. The acceptance harness compiles (`assembleAndroidDeviceTest` passed). README's 636 is stale, so use 930.
- **Device route** (evidence/003-device.md, read it in full): the v2→v3 upgrade with a split weekly series; the worked example on API 26 and API 36; exact delivery within a second; the inexact case 1 min 54 s late; reboot reconciliation on API 26 (see the reboot row there); icons; splash before and after U-8; cold launch with no second splash. The "Not done on a device" list there is authoritative for what stays host-only.

Corrections since your draft (decisions.md: "Code review 001 dispositions", "Re-review dispositions", S-10):
1. **R1-2:** `forget` is now `pending` and the KDoc is fixed. Passed reminders that may still fire stay in the scheduled record with their alarm untouched until they are delivered, cancelled, or more than the late window late. Your disagreements 1 and 2 are resolved this way, so describe that behaviour.
2. **R1-1:** the reconciler's background generation runs only for series that have a reminder template, through today + 14. Series without a template keep D-36 unchanged (generated when browsed, absence capped at today − 7). The U-1 relaxation applies to template series only and is a default for owner review. Fix DATA_MODEL, ARCHITECTURE, P-18 and any text that says all series are generated ahead.
3. **R1-3 supersedes the first half of C-14:** on restart (re-enabling a repeat on a former series row), the new piece takes the draft's reminder as its template, with the −6..+6 window enforced. C-2's keep-the-old-template rule applies to splits only.
4. **R1-4:** keep your C-5 side-effect text (owner review).
5. **R1-5:** at the cap of 50, a group of reminders with equal instants is never cut.
6. **R1-7:** the exported `dayflow://task` VIEW filter is removed, and the notification uses an explicit intent. Remove that part of P-28 and disagreement 7. Add the R2-2 note: the launcher activity stays exported, so an explicit intent from another app can still open a task editor. This was reviewed as harmless and accepted as is.
7. **R1-8:** "Moved N tasks" counts only rows whose week changed; see agents/012-impl-b-result.md for the no-change and selection behaviour. Limitation R2-3: the count compares against the planner's last snapshot, so a stale snapshot can miscount the snackbar but never the data.
8. **U-8/S-10:** the splash mark in `res` wraps the supplied geometry in a 0.92 scale group around the centre, and `docs/branding/` stays unedited. The device check confirmed the "D" corner was clipped before and is square after, on both API levels. Fix D-41, P-27, the DESIGN splash section and disagreement 8.
9. **Limitations to publish:** R2-1 (more than 500 reminders in one minute could exceed AlarmManager's per-app limit; unreachable in single-user use); R2-3; the Recents reopen observed once and not reproduced (evidence/003-device.md, AC-47 row); zone, time and DST changes and notification-permission denial are host-tested only; Doze and phone-maker battery restrictions are untested; the spoken TalkBack walkthrough is deferred by the owner.
10. **Remote deletion of the two merged branches:** keep it out of ROADMAP. It is task housekeeping and stays in the task audit only.
11. Your numbering (D-37..D-41, P-23..P-28) and your treatment of D-37 and D-38 as owner-confirmed stand. Keep `[owner review]` wording for the defaults: S-05, copy, the 24-hour window, the 50 cap, the ±6 window, missed-delivery reasons, the R1-1 relaxation, the C-5 side effect and the 24-hour History time format.

Ownership (write): `README.md`, `AGENTS.md`, `CLAUDE.md`, and in `docs/`: `ROADMAP.md`, `PRODUCT_SPEC.md`, `V1_SPEC.md`, `DATA_MODEL.md`, `DECISIONS.md`, `DESIGN.md`, `ARCHITECTURE.md`, `IMPLEMENTATION_PLAN.md`. Do not touch code, tests, `docs/branding/`, `docs/tasks/` or workflow files. Link task evidence by relative path (`docs/tasks/2026-12-06-trial-readiness/evidence/…`). Don't claim anything the evidence doesn't show.

Checks: none; this is documentation only. Before returning, grep for `pending]` across your files and confirm there are no hits.

Return (≈200 words): the files changed, the corrections applied per item above, anything you left out and why, and the result of the marker grep.

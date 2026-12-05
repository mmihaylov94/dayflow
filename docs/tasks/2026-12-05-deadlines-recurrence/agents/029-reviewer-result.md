**Gate verdict:** I'm closing the gate. There are no blocking findings in the reviewed scope (snapshot `23c55047…c44f`, unchanged).

## How I assessed the evidence
I read `c:\Users\mmiha\Programming\Dayflow\docs\tasks\2026-12-05-deadlines-recurrence\evidence\emulator-acceptance.md` (pass 3) and looked at screenshots 15 and 16.

- **#19, R-13 re-entry (screenshot `15-overview-visible-after-edit.png`):** with the list at the top, an existing task was edited to be due today and saved. When the editor closed, "Due today 1" was the first row, directly under the header, and the list was still at its top. This is exactly the case the old remembered key missed. It confirms the new `KeepAtTopEffect` comparison with the last layout, and the hoisted `listState` keeping its layout across the editor. Pass.
- **#21, R-10 on the same screen (screenshot `16-overview-same-screen-reopen.png`):** the only due task was completed from the overview, which then hid. Reopening it from its category row brought "Due today 1" back at the top without leaving the screen. So the rewrite didn't break the original R-10 path. Pass.
- **#20, weekly creation:** a weekly task with its first due date tomorrow shows exactly one occurrence next week. That fits the unchanged create path and the R-12 changes. Pass.
- **Retained snapshot-003 evidence:** keeping the upgrade-in-place and `HeaderSemanticsAcceptanceTest` results is justified. The schema hash is unchanged, pass 3 was installed with `install -r` over the pass-2 data, and the only screen change was the scroll effect.

## Residual items
1. **R-14** (completed rows between the anchor and P are relinked to the new series when a repeat is re-enabled): acceptable as a deferred follow-up. It creates no duplicates and loses no rows, and nothing visible changes; only which series a past completed row belongs to differs. I traced this in D027.
2. **No automated test for R-13:** acceptable. There is no host-test seam for this scroll behaviour, and it is now observed on the device (#19). A Compose UI test would be an optional hardening step.
3. **Optional audit fix:** pass 3's recorded window is 22:31–22:36, but screenshot 16 shows 10:37. Widening the window to 22:37 would make the record match.

The two owner observations in the evidence (the date picker following the device locale, and no collapse control after "Show all N") are UX notes outside this review. They are not code defects in the reviewed scope.

## Remaining evidence gaps
- CI hasn't run.
- Spoken TalkBack is deferred, as instructed.
- The screenshots show only the end state. That the overview was absent before each step comes from the written procedure in the evidence file, not from an earlier screenshot.

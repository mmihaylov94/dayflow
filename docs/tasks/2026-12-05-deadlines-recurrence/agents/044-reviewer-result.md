**Outcome:** V-2 and V-4 are both closed. I'm closing the gate for snapshot `a5d6fb32…a2cd`: there are no blocking findings in the reviewed scope. None of the items that weren't run blocks the gate. The API 26–33 week start and TalkBack are limitations to report. CI is still required before delivery, separately from this gate.

I assessed `c:\Users\mmiha\Programming\Dayflow\docs\tasks\2026-12-05-deadlines-recurrence\evidence\011-p002-emulator.md` and looked at screenshots 19 and 22–27. The APK was built from snapshot 010 and installed with `install -r` over existing data. App data was never cleared.

## V-2 ("Show fewer" scroll): closed
- **P3, screenshot 19:** with 11 tasks due today, the user scrolled down to the toggle and tapped "Show fewer". The list ends with the "Due today" heading (count 11), three rows and "Show all 11" on screen together. That is exactly what V-2 asked for, on the case K-5/V-2 accepted (10 or more due today).
- **P1, P2 and P4 (screenshots 17, 18, 20, 21):**
  - collapsed shows 3 rows plus "Show all 11";
  - expanded shows all 11 plus "Show fewer";
  - with 4 left it stays expanded;
  - at 3 left the toggle disappears.

  This matches item 3 of the prompt.
- **One branch not run on the device:** the fallback for when the section doesn't fit (the second scroll, at 200% text in a short window). It falls back to the older scroll-to-toggle behaviour, which I've already reviewed in the source. This doesn't block the gate.

## V-4 (label record): closed
Screenshot 22 shows all three things V-4 required:
- overview rows ("Weekly review", "P2 due 1", "P2 due 2") with only the title;
- category rows still showing "Due today";
- "Overdue · 5 Dec" both in the expanded "Overdue (1)" section and under the category.

The uiautomator dump described in P5 agrees.

## Pickers (item 5)
- **en-US:**
  - Screenshot 25 (repeat flow) shows Monday in the first column and the headline "Dec 6, 2026".
  - Screenshot 24 (deadline flow, text input) shows `12/06/2026` for 6 Dec, so entry is month-first.
  - The record states that rotation and save/reopen keep 11 Dec.
- **en-GB:**
  - Screenshot 26 (deadline flow) shows Monday first and the headline "11 Dec 2026", opened on the saved 11 Dec.
  - Screenshot 27 shows `16/12/2026` with the headline "16 Dec 2026", so entry is day-first.
  - Saving and reopening keep 16 Dec, and the repeat flow keeps Thu 17 Dec.
- **After a force-stop**, all three dates were unchanged.
- **Nit (evidence record only):** `23-p002-picker-due-enUS.png` is listed as P6 (deadline picker, Monday first) but shows the editor before the picker opened. Coverage isn't affected: both flows share `DueDatePickerDialog`, en-US Monday-first is shown in screenshot 25, and the en-US deadline flow is shown in screenshot 24. The screenshot table in 011 should be corrected.

## Items not run
1. **The two bug sequences and the re-enable prompt on the device:** not blocking.
   - The behaviour is in the data layer and ViewModel. It is covered by host tests with repeated generation and a database reopen (`RecurrenceReviewRegressionTest` 2/2, `TaskSeriesChainTest` 50/50), plus the `saveScopeChoice` and ViewModel prompt tests.
   - The prompt reuses the existing scope dialog, which was already observed on the device in pass 1.
   - Record it as host-verified only.
2. **API 26–33 week start (K-6):** a limitation to report in the PR. Only API 36 was observed; on older releases the calendar may start on the locale's own first day. Dates are not at risk.
3. **Spoken TalkBack:** still outstanding and deferred, as instructed.
4. **CI:** the three required checks still have to pass on the final PR head before delivery (prompt 002). This is outside my source gate.

The other observations in 011 aren't product defects:
- Landscape grid scrolling is stock Material behaviour.
- The System UI ANR came from the emulator.
- The stray scripted taps made no data change.

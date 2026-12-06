# Prompt 003: manual acceptance on API 32 (system locale en-US, then en-GB)

- **Device:** emulator-5556, AVD `Dayflow_API_32` (Android 12L, API 32, google_apis x86_64). This emulator was created for this task and holds no owner data.
- **Build:** the debug APK from snapshot 018 (fingerprint `25cd3017bfd5f301db3e5cb968559c66beabad2b237504b9d89c4ee98e3ec517`), installed with `adb install -r`.
- **Date on the device:** Sunday 6 December 2026.
- **Method:** I drove the real app with `adb shell input` and read the UI with `uiautomator dump`. Unlike the device test, this run uses the real system locale, not a forced activity locale.
- **Screenshots:** `../screenshots/30-p003-api32-*.png` to `44-p003-api32-*.png`.

## System locale

| Phase | `persist.sys.locale` | `system_locales` | Configuration |
|---|---|---|---|
| Baseline (as found) | empty | `en-US` (D052 recorded null earlier in the round) | `en-rUS` |
| en-GB phase | `en-GB` (set as root, then reboot) | `en-GB` | en-GB; the status bar shows a 24-hour clock |
| Restored | `en-US` | `en-US` | `en-rUS` (`am get-config`), adbd unrooted |

On API 32, `setprop` refuses an empty value for a `persist.` property, so `persist.sys.locale` could not be put back to empty. I set it to `en-US` instead, which matches `ro.product.locale` and gives the same effective locale as the baseline.

## Results

In every picker below, the weekday headers run Monday to Sunday from the left, with Monday at x 99–225 and Sunday at x 855–980. Tue 1 Dec sits in the second column (x 225–351), under the Tuesday header, and Fri 11 Dec sits at x 603–729.

| # | Locale | Flow | Checks | Result | Screenshots |
|---|---|---|---|---|---|
| 1 | en-US | Deadline (Due date → Pick date) | Calendar starts on Monday; headline "Dec 6, 2026"; after choosing Dec 11 the entry shows `12/11/2026`, labelled "Date, MM/DD/YYYY"; OK shows "Fri 11 Dec 2026"; Save shows the row "Due Fri 11 Dec"; reopening selects "Friday, December 11, 2026" and the entry shows `12/11/2026` | Pass | 30, 31, 32 |
| 2 | en-US | Repeat start (Repeat → Weekly → "Choose the first due date") | Calendar starts on Monday; Dec 11 gives `12/11/2026`, "Date, MM/DD/YYYY"; OK shows "Fri 11 Dec 2026" and "Repeats every Friday"; Save shows the row "Due Fri 11 Dec"; reopening shows Weekly with "Repeats every Friday", Pick date selects "Friday, December 11, 2026", and the entry shows `12/11/2026` | Pass | 33, 34, 35, 36 |
| 3 | en-GB | Deadline | Calendar starts on Monday; headline "6 Dec 2026"; cells read "Tuesday, 1 December 2026"; Dec 11 gives `11/12/2026`, "Date, DD/MM/YYYY"; Save shows "Due Fri 11 Dec"; reopening selects "Friday, 11 December 2026" and the entry shows `11/12/2026` | Pass | 37, 38, 39 |
| 4 | en-GB | Repeat start | Calendar starts on Monday; Dec 11 gives `11/12/2026`, "Date, DD/MM/YYYY"; "Repeats every Friday"; Save shows "Due Fri 11 Dec"; reopening selects "Friday, 11 December 2026" and the entry shows `11/12/2026` | Pass | 40, 41, 42, 43, 44 |

## Notes

- **App labels:** the app's own labels ("Fri 11 Dec 2026", "Due Fri 11 Dec") use the app's fixed format in both locales. That is existing behaviour and is not part of prompt 003.
- **Test tasks:** "P3 US deadline", "P3 US weekly", "P3 GB deadline" and "P3 GB weekly" remain in the app on this task emulator. No owner data was touched.
- **One tap had no effect:** the first tap on "Pick date" right after typing the en-GB deadline title opened nothing, because focus was still settling. A second tap opened the picker. This matches the earlier "focus before typing" handling in this round and is not a product defect.

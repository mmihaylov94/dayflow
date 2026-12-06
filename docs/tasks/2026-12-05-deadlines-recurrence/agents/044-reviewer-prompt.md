Assignment: D044, dayflow-code-reviewer, W-reviewer, resume, EMULATOR RESULTS for your conditional gate (prompt 002), READ ONLY
Goal and done condition: Assess the emulator results you asked for in agents/043-reviewer-result.md. Then close your gate for snapshot a5d6fb32…a2cd, or name what still blocks it.
Evidence: evidence/011-p002-emulator.md (with screenshots 17–29 in evidence/screenshots/). It covers the snapshot 010 APK on emulator-5554, API 36.
- V-2: 11 due today. "Show fewer" pressed after scrolling to the toggle brought back the heading, 3 rows and the toggle (P3). The "section doesn't fit" second scroll was not run on the device (no 200% run).
- V-4 label record (P5): overview rows have no "Due today" subtitle (dump shows the title only); category rows keep "Due today"; Overdue rows keep "Overdue · 5 Dec".
- Collapse and expand (P1, P2): 3 rows plus "Show all 11", then all 11 plus "Show fewer". Completing while expanded (P4): 4 left stays expanded; at 3 left the toggle disappears.
- Pickers, both flows:
  - en-US: Monday first, headline "Dec 6, 2026", input MM/DD/YYYY. The selection survives rotation; save and reopen keep Fri 11 Dec.
  - en-GB: Monday first, headline "11 Dec 2026", input DD/MM/YYYY. Typing 16/12/2026 saves as "Due Wed 16 Dec" and reopens on 16 Dec. The repeat flow gives "Repeats every Thursday", and save and reopen keep 17 Dec.
  - All three dates are unchanged after a force-stop.
- Not run on the device: the two bug sequences and the re-enable prompt (host tests only, including DB reopen); API 26–33 (K-6); spoken TalkBack (deferred).
- Device settings are restored (en-US, auto-rotate, font 1.0, non-root).
Ownership: READ ONLY. Do not reread unchanged source.
Return:
- V-2 and V-4 each closed or still open;
- your final gate verdict for this snapshot;
- whether any not-run item blocks the gate, or is a limitation to report.

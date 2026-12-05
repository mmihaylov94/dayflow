I fixed the wording of finding 3 (P2-11) in `TaskEditorScreen.kt`. Only comments changed; no code did.

**Exact comment changes since D024** (old, then new; ellipses mark unchanged text):

1. **`FieldTarget` KDoc, second line:**
   - Old: ` * field's error text, shown after the area so the complete error is visible even when the area does not fit.`
   - New, now three lines:
     ```
      * field's error text, shown after the area so the complete error is visible even when the area does not fit, unless
      * the viewport shrinks afterwards, for example when the keyboard opens only after the scroll (P-16).
     ```
2. **Comment above the second scroll, line 2 and a new line 3:**
   - Old: `// may scroll out of view (the field stays focused and partly visible). Otherwise nothing moves.`
   - New:
     ```
     // may scroll out of view (the field stays focused and partly visible). Otherwise nothing moves. Skipped if
     // the first scroll is cancelled.
     ```
3. **Catch comment:**
   - Old: `// Otherwise only the scroll was cancelled, …`
   - New: `// Otherwise only a scroll was cancelled, …`
4. **Acknowledgement comment:**
   - Old: `// Acknowledged only once the scroll has ended: clearing the request restarts this effect, which would cancel it.`
   - New, now two lines:
     ```
     // Acknowledged only once both scrolls have ended: clearing the request restarts this effect, which would cancel
     // them.
     ```
5. **`LabeledField` KDoc, last sentence:**
   - Old: `The field's error text is shown afterwards through [FieldTarget.error], so when even the field and its error do not fit, the complete error is visible and the top of the field may scroll out of view.`
   - New:
     ```
      * cannot fit) it covers only the field and its supporting or error text (R1-D1). [LabeledField] does not attach
      * [FieldTarget.error]: callers attach it to the field's error (or supporting) text, which is shown after the area, so
      * when even the field and its error do not fit, the complete error is visible and the top of the field may scroll out
      * of view.
     ```

Changes 3 and 4 reword comments that were already there at 3fb5061. Both are inside the focus effect comments you named.

**No code changed:** I filtered `git diff -U0` against 3fb5061 to the lines that aren't comments. They are the same 7 D022 code changes as before:
- The `FieldTarget` constructor gets the third `error` value.
- The three `remember` calls create the extra requester.
- `target.error.bringIntoView()` is added.
- The requesters are attached on the Title, Notes and Category `Text`.

The file is now 27 lines added and 11 removed against 3fb5061, up from D022's 21 and 9 only because of these comment lines. No added line is over 120 characters. The only line over 120 in the diff is the old acknowledgement comment, which this change removes.

**Checks:** none run, as instructed. No Gradle run and no install, so the emulator still has the D024 build from 16:24:07.

Changed file: `c:\Users\mmiha\Programming\Dayflow\apps\mobile\composeApp\src\commonMain\kotlin\app\dayflow\planner\TaskEditorScreen.kt`

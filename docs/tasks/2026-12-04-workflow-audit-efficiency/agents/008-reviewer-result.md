D008 independent review of frozen fingerprint 3b65064a…e80fe314.

Blocking
1. [P2] Windows case aliases can make a new audit record invalidate itself — task-record.mjs:109. The protected-evidence check compares path spelling case-sensitively. On Windows, Status.md or agents/Execution.md resolves to the generated view, passes the check and is hashed. writeViews() then replaces that file, so the newly appended record immediately fails evidence validation on subsequent reads/renders. Compare protected references using canonical filesystem identity, with Windows case handling, before appending anything. Add a regression asserting case aliases are rejected without creating a record or changing views.

Optional
2. Use “rows” rather than “records” for the unidentified count — audit-report.mjs:290. unidentified.length counts grouped agent rows; multiple stop events for one identity can produce one row. “Stop-only rows” avoids implying an exact raw-event count.

No additional blocking findings in the reviewed scope. The manifest preserves the original fingerprint byte sequence; evidence hashing accounts for checkout line endings; stop-only classification retains existing measurements and schemas; verification reuse remains an explicit reviewed decision rather than an automatic Markdown exemption.

No checks were executed by this reviewer. Actual verification results are pending, and the gate remains open for the Windows fix and its regression evidence.
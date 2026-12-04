Result: D003, dayflow-test-writer, W-test (runtime a7759b025bf1a075c). Completed 2026-12-04 ~14:48Z
(100345 ms runtime-reported, 12 tool uses). Saved verbatim from the agent's final report.

RED is confirmed. 4 of the 6 new tests fail on the unfixed code, and the 2 guard tests pass. Production code is untouched.

**Tests added** (all in `c:\Users\mmiha\Programming\Dayflow\tools\workflow\agent-audit.test.mjs`, L381–L503, after the existing coordinator test at L366). They use helpers `sdkMain` and `rowWhere` and the existing `api()`/`bindings`, with synthetic prompt-free events.

| # | Test (L) | Result on unfixed code |
|---|---|---|
| 1 | `an unattributed-agent main-thread request labelled sdk (VS Code) is reported as coordinator usage` (L385) | **FAIL** |
| 2 | `only main-thread labels are coordinator; side labels, compaction and agent_id keep their own rows and every total is preserved` (L395) | **FAIL** |
| 3 | `sdk coordinator rows stay per bound session and sessions bound to another task are excluded` (L443) | **FAIL** |
| 4 | `guard: one request ID delivered as sdk and as prompt_suggestion is counted once with uncertainty` (L460) | pass (guard) |
| 5 | `coordinator classification of sdk requests is consistent across CSV, Markdown and saved aggregation` (L474) | **FAIL** |
| 6 | `guard: a previously saved unattributed sdk row still validates and is reported unchanged, not reclassified` (L489) | pass (guard) |

**Command, run on the real checkout:**
- `node --test tools/workflow/agent-audit.test.mjs` gives 34 tests, 30 pass, 4 fail.
- `DAYFLOW_REQUIRE_OVERRIDES=1 node --test tools/workflow/agent-audit.test.mjs` gives the same 34 / 30 / 4.
- The 28 pre-existing tests all still pass.

**Verbatim failing assertions:**
1. The minimal case (scope check at L387):
   ```
   AssertionError [ERR_ASSERTION]: Expected values to be strictly equal:
   + actual - expected
   + 'unattributed'
   - 'coordinator'
   ```
   The two assertions before it passed: one row, and no extra rows.
2. Mixed session. The first assertion is `one coordinator row per source label`: `actual: []`, `expected: [ 'repl_main_thread:outputStyle:Explanatory', 'sdk' ]`. The later assertions (side labels, agent_id precedence, totals and coverage) are not reached on unfixed code. I checked them with a scratch fix (below).
3. Isolation: `actual: []`, `expected: [ 'session-1', 'session-2' ]`, from `deepStrictEqual` on the coordinator rows' session IDs.
4. Output consistency: `assert.ok(toCsv(report).includes(',"","coordinator","sdk",'))` failed (`actual: false, expected: true`). The CSV shows the row as `"","unattributed","sdk"` with the warning "No agent ID or recognized coordinator source; usage is not assigned by timing."

These failures reproduce the reported bug: a bound request with no `agent_id` and `query_source:'sdk'` is classified `unattributed` instead of `coordinator`. Case 1 fails on the scope itself rather than on setup or compilation.

**What the tests cover beyond the diagnosis cases.** Test 2 also covers a missing `query_source` (stays `unattributed`), two `sdk` requests merging into one coordinator row, and the `repl_main_thread:outputStyle:Explanatory` label as a separate coordinator row. Total request count, all four token totals and `token_field_coverage` are compared to sums computed from the input events.

**Check that the tests can go green.** I made a scratch copy of `tools/workflow` under `C:\Users\mmiha\AppData\Local\Temp\claude\s\355658740379\scratchpad\greencheck` and patched `aggregate()` there. The patch treats `sdk`, `repl_main_thread` and `repl_main_thread:*` as coordinator, with `groupName = 'coordinator:' + source`. All 34 tests passed in that copy, so the full assertion set is consistent with DEC-1 and DEC-2. The shared checkout was not touched.

**Environment:**
- HEAD is `b31ce8519bc6e9a21c75641e4427ecdd04cb8ab3`.
- `git hash-object` gives `59fb9452b0b323b38e22545b0894573f59392b60` for `agent-audit.test.mjs` (modified) and `d934080d8a1a1cbcad3fee422b5783605731bcd6` for `audit-report.mjs` (unchanged).
- Node is v26.13.1 on Windows 11 (10.0.26300), run under Git Bash.
- `git status` shows only the modified test file and the untracked task directory.

**Product defects beyond the diagnosis:** none found.
- A fix must make the group key include the label, as DEC-2 requires. A bare `groupName = 'coordinator'` would merge labels and make the row's `query_source` depend on file order.
- The mixed-session test pins this by expecting separate `sdk` and `repl_main_thread:outputStyle:Explanatory` rows.

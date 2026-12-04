Result: D004, dayflow-bug-investigator, W-investigator (runtime ab488177b42f2db4a, resumed). Completed 2026-12-04
~14:55Z (254764 ms runtime-reported, 9 tool uses). Saved verbatim from the agent's final report.

**Verdict: CONFIRMED.** All four RED failures come from the diagnosed exact-match coordinator rule at `audit-report.mjs` L172. None comes from setup, helpers or fixtures. The checkout is unchanged: HEAD b31ce85, `audit-report.mjs` d934080d…, `agent-audit.test.mjs` 59fb9452…, and `git status` shows only the modified test file and the task directory. My D001 diagnosis stands.

## Rerun
`DAYFLOW_REQUIRE_OVERRIDES=1 node --test tools/workflow/agent-audit.test.mjs` (Node v26.13.1) gives 34 tests: 30 pass, 4 fail. The 28 original tests and the two guards (L462, L489) pass. Each failure value is what the old rule produces: scope `unattributed` instead of `coordinator`, so no coordinator rows. Small correction to the handoff: the minimal failure is at **L388**; L387 (`agents.length === 1`) passes.

| Test | Failing assertion | Actual |
|---|---|---|
| L385, minimal `sdk` | L388 | `'unattributed'`, expected `'coordinator'` |
| L395, mixed session | L418 | `[]`, expected `['repl_main_thread:outputStyle:Explanatory','sdk']` |
| L443, isolation | L455 | `[]`, expected `['session-1','session-2']` |
| L474, CSV/Markdown/saved | L477 | CSV row shows `"","unattributed","sdk"` |

## Proof of cause
I ran the unchanged test file against scratch copies of `tools/workflow`, each differing from the checkout only in the classifier lines.

| Variant | Result | Meaning |
|---|---|---|
| Control (identical copy) | Same 4 failures, same lines | The failures do not depend on where the checkout lives |
| Rule only: `sdk` / `repl_main_thread` / `repl_main_thread:*`, one shared `coordinator` group | 33/1; only L418 fails | Fixing L172 alone turns L385, L443 and L474 green. What remains is the DEC-2 one-row-per-label requirement |
| Rule plus `groupName = 'coordinator:' + source` | 34/0 | The diagnosed rule plus DEC-2 is enough |
| Too broad: every no-agent label except `compact` | Fails L374 (existing test) and L418 | Treating side requests as coordinator is caught |
| `sdk` and exact `repl_main_thread` only | Fails L418 | The `repl_main_thread:*` part of DEC-1 is pinned |
| Agent precedence broken (coordinator check runs before `agent_id`) | Fails L420 (sdk row count 3, expected 2) | Agent precedence is pinned |

Two runs of the precedence and prefix mutations failed to apply their edit because the file has CRLF line endings. Those runs used unmodified copies, so I discarded them and reran with line-based edits. Only the reruns are reported here.

## Over-specification beyond DEC-1..3
None found.
- The `query_source` label checks (L389, L418, L486) and the absent unattributed warning (L392) follow DEC-1 and DEC-2.
- The CSV check (L477) and Markdown check (L478) match the existing column order and row format.
- Nothing pins row order, `report_id` or coordinator warnings.
- Harmless details: L489 edits summary fields that `aggregateSaved` recomputes anyway, and L451-452 bindings have no `branch`, which `aggregate` does not check.

## Where tests pass trivially today
- The two guards (L462, L489) pass on unfixed code by design; they exist to catch regressions in a fix.
- The totals checks at L436-440 always hold, because totals are sums over rows. They only catch a fix that drops or duplicates requests.
- L457 (another task's session is excluded) also already passes.

## Gaps (optional additions)
1. **Prefix exactness is not pinned.** A rule using `startsWith('repl_main_thread')` without the colon passed all 34 tests. By reading the tests (not run), `startsWith('sdk')` would also pass. A near-miss label such as `repl_main_threadX` or `sdk-helper` that must stay unattributed would close this.
2. **One session with both exact `repl_main_thread` and `sdk` is not tested.** The per-label grouping is covered only through `sdk` plus the output-style variant.
3. **No re-export test across the scope change.** Nothing checks a refresh where the saved snapshot has an `unattributed | sdk` row for a session that is still available locally. The refresh should end with only the coordinator row and unchanged counts. Today's code is safe by construction, because refresh replaces rows by session at L378. An existing test covers that mechanism with agent rows.
4. **`hook_agent` without `agent_id` is not pinned as unattributed.** Only the generic unknown-label case covers it.

Scratch evidence (read-only, nothing written to the repository):
- `C:\Users\mmiha\AppData\Local\Temp\claude\s\355658740379\scratchpad\red-run.txt`
- `C:\Users\mmiha\AppData\Local\Temp\claude\s\355658740379\scratchpad\redcheck\` (variant copies plus `control.txt`, `ruleOnly.txt`, `rulePerLabel.txt`, `allNoAgent.txt`, `sdkOnly.txt`, `precedenceBroken.txt`, `prefixNoColon.txt`)

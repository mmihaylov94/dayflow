Result: D006, dayflow-test-writer, W-test (runtime a7759b025bf1a075c, resumed). Completed 2026-12-04
(37072 ms runtime-reported, 3 tool uses). Saved verbatim from the agent's final report.

I added four guard tests after the RED block and did not run anything, as instructed.

**Tests added**, all in `c:\Users\mmiha\Programming\Dayflow\tools\workflow\agent-audit.test.mjs`:

| Gap | Test | Line |
|---|---|---|
| 1 | `near-miss labels are not coordinator: they stay unattributed under their own label` | L504 |
| 2 | `hook_agent without an agent ID stays unattributed rather than becoming coordinator or an agent` | L515 |
| 3 | `exact repl_main_thread and sdk in one session are two coordinator rows, one per source label` | L524 |
| 4 | `re-exporting a task over a saved unattributed sdk row replaces it with the coordinator row and preserves every total` | L542 |

- **Gap 1** uses `repl_main_threadX`, `sdk-helper` and `sdk:x`. Each must stay `unattributed` under its own label, with 0 coordinator rows.
- **Gap 2** checks that a `hook_agent` request with no `agent_id` is a single `unattributed` row with `agent_id` null.
- **Gap 3** has two `repl_main_thread` requests and one `sdk` request in one session. It expects 2 coordinator rows (2 requests with 40 input tokens, and 1 request with 20) and an overall total of 60 input tokens.
- **Gap 4** uses the temp-repo fixture, binds `session-1`, writes two `sdk` events and exports once.
  - It then rewrites `metrics/agents.json` into the old shape (`unattributed | sdk`, `coordinator_rows` 0), without any fixture under `docs/tasks`.
  - It re-exports with `exportReport`, the existing refresh path, while the raw events are still local.
  - It expects exactly `[['session-1','coordinator','sdk']]`, `coordinator_rows` 1 and `other_rows` 0.
  - It also expects the request count, `tokens`, `token_field_coverage` and `total_tokens` to equal the legacy snapshot's, and the file on disk to match.

**Original RED block:** it is unchanged. `git diff -U0` against HEAD shows a single pure-addition hunk (`@@ -380,0 +381,189 @@`) with no deleted or modified lines. The RED tests still occupy L381–L503, and the new tests start at L504. I did not record a hash of the block before editing, so this rests on the diff. The `sed -n 381,503p` hash is `d98de86969ef514200213fd4ba3e0f52a7f34756`.

**Resulting hash:** `git hash-object tools/workflow/agent-audit.test.mjs` is `06fedc5187ea06930aa70120d01fbec059edd18f`.

**Expected behaviour against the old code, which I did not run:**
- Gap 3 should fail, because `sdk` is not recognised.
- Gap 4 should fail only at its final scope assertion. On unfixed code the first export already yields `unattributed`, so the rewritten legacy snapshot is the same as the original one.
- Gaps 1 and 2 should pass on unfixed code, so they are guards.

**Contract questions:** none blocking. Gap 4 relies on the existing refresh rule that a snapshot whose source events are all still local may be replaced by a fresh export. If the implementation keeps `source_event_ids` provenance as it is now, the refresh should not throw.

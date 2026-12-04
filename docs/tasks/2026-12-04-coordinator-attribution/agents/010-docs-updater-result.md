Result: D010, dayflow-docs-updater, W-docs (runtime a8a1ca99061c6ce8d, resumed). Completed 2026-12-04
(12380 ms runtime-reported, 2 tool uses). Saved verbatim from the agent's final report (HTML entities
rendered as plain characters).

I applied both edits to `C:\Users\mmiha\Programming\Dayflow\docs\AGENT_AUDIT.md`, with your four corrections folded in. I ran no commands. The diff has about 28 added lines, over your ~20 target, because I kept the table.

**Diff 1: attribution rules (around the old L260).**

Removed:
```
Requests without an agent ID or recognized coordinator/compaction source stay unattributed. Only
documented request IDs
```
Added in its place, with the unchanged "Only documented request IDs…" continuing after it:
```
An `agent_id` attributes a request to that agent, and `query_source` `compact` is compaction. A
request is coordinator usage only if its session is explicitly bound to the task, it has no
`agent_id`, and its `query_source` is one of these main-thread labels:

| Label | Meaning | Evidence |
| --- | --- | --- |
| `sdk` | Main thread in SDK/headless mode (VS Code extension, `claude -p`, SDK apps) | Observed in captured VS Code sessions |
| `repl_main_thread` | Main thread in the terminal | Claude Code source and existing tests; not observed in captured data |
| `repl_main_thread:<variant>` | Terminal output-style variants | Claude Code source only; not observed |

Every other or missing label (for example `generate_session_title`, `prompt_suggestion`, `hook_agent`
without an `agent_id`, or an unknown one) stays unattributed under its own label. Model, timing, cwd
or a missing `agent_id` alone never attribute a request. Coordinator rows are one per session and
source label. These labels are undocumented Claude Code internals (the official docs list only
examples, not `sdk`). They were checked against Claude Code 2.1.334 (CLI) and 2.1.336 (VS Code
bundled binary) on 2026-12-04; unknown or future labels stay unattributed.

```

**Diff 2: saved snapshots (inserted after "Raw local observations and saved snapshots are not silently mixed in comparison reports.").**
```
Saved snapshots keep the attribution they were exported with; the coordinator-attribution fix did not
refresh historical snapshots. A per-task re-export recomputes attribution for sessions with local
observations (and refuses if a previously recorded source event of such a session is missing).
Sessions retained without local observations keep their old scope, so a refreshed snapshot can mix
pre-fix and post-fix rows. Snapshots exported with older code elsewhere (for example on the Linux VM)
also keep their scopes. A saved `unattributed | sdk` row comes only from a pre-fix export. Do not
aggregate a pre-fix and a post-fix snapshot of the same task: the same requests would count twice
(`--saved` reads one snapshot per task).
```

**Statements I could not support from my own inspection:** I did not check the code. The evidence labels, the version and date checks, the "official docs list only examples, not `sdk`" claim, and the re-export and refusal behavior all come from your brief and DEC-1..3.

Result: D009, dayflow-docs-updater, W-docs (runtime a8a1ca99061c6ce8d). Completed 2026-12-04 (15017 ms
runtime-reported, 2 tool uses). READ ONLY draft; nothing applied. Saved verbatim from the agent's
final report (HTML entities rendered as plain characters).

I found one statement to change, plus one addition in `docs/AGENT_AUDIT.md`. Nothing is applied.

## Proposed edits in `C:\Users\mmiha\Programming\Dayflow\docs\AGENT_AUDIT.md`

**Edit 1 (L260-262): replace the unattributed sentence.**

Old text:
```
Requests without an agent ID or recognized coordinator/compaction source stay unattributed. Only
documented request IDs (or client IDs) are deduplicated; requests with neither remain separate
observations with duplicate uncertainty.
```

New text:
```
Attribution uses the request's `agent_id` and `query_source`. A request with an `agent_id` belongs to
that agent, and `query_source` `compact` is compaction. A request counts as coordinator usage only if
its session is explicitly bound to the task, it has no `agent_id`, and its `query_source` is exactly
`sdk`, exactly `repl_main_thread`, or starts with `repl_main_thread:`.

| Label | Meaning | Status |
| --- | --- | --- |
| `sdk` | Main thread in SDK/stream-json mode (VS Code extension, `claude -p`, SDK apps) | Observed |
| `repl_main_thread` | Main thread in the terminal | Observed in installed code |
| `repl_main_thread:<variant>` | Terminal output-style variants | Source evidence only, not observed |

Every other or missing label (for example `generate_session_title`, `prompt_suggestion`, `hook_agent`
without an `agent_id`, or an unknown label) stays unattributed under its own label. Model, timing, cwd
or a missing `agent_id` alone never attribute a request. Coordinator rows are one per session and
source label. These labels are undocumented Claude Code internals: the official docs list only
examples, and `sdk` is not among them. Identification relies on the installed 2.1.334/2.1.336 code,
and unknown future labels stay unattributed until the rules are updated.

Only documented request IDs (or client IDs) are deduplicated; requests with neither remain separate
observations with duplicate uncertainty.
```

I wrote "Observed" for `sdk` and `repl_main_thread` in the table on the assumption that DEC-1..3 and the plan support it. The brief says only the `repl_main_thread:` variants are "not observed". If `repl_main_thread` itself was seen only in source and not in a run, change that row to "Source evidence only".

**Edit 2 (after L245, "Raw local observations and saved snapshots are not silently mixed..."): add a short paragraph.**

```
Saved snapshots keep the attribution they were exported with. Snapshots exported before the
coordinator-attribution fix can show `unattributed | sdk` rows in `--saved` until a per-task export
replaces them. That export replaces rows only for sessions still available locally, so historical
snapshots were not refreshed by the fix.
```

## Files checked, no change needed

- `C:\Users\mmiha\Programming\Dayflow\README.md`, `AGENTS.md` and `CLAUDE.md` contain no matches for these terms. `CLAUDE.md` mentions the coordinator only as a role.
- `docs/CLAUDE_WORKFLOW.md`, `docs/WORKFLOW_EXECUTION.md` and `docs/WORKFLOW_SOURCES.md` use "coordinator" only as the workflow role.
- Every `.claude/agents/*.md` and `.claude/skills/*/SKILL.md` file I matched uses "coordinator" as the role only.
- `.claude/skills/dayflow-audit/SKILL.md` line 13 says "Report ... unattributed requests ..." and is still accurate.

## Open questions

1. **Re-export wording:** L231-237 says refreshing a session requires all previously recorded source event IDs to be available locally, and refuses otherwise. The brief says a re-export "replaces rows for sessions still available locally". My Edit 2 wording follows the brief. Please confirm that a re-export of a session with complete local events fully recomputes its attribution. If it does, no wording change is needed beyond Edit 2.
2. **Observed status of `repl_main_thread`:** see the note under Edit 1.

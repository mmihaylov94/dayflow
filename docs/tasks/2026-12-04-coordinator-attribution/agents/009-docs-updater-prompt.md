Assignment: D009, dayflow-docs-updater, logical worker W-docs, new, phase Verify (group G4, READ ONLY draft, parallel with D007 checks and D008 review)

Goal and done condition: Draft (do NOT apply) the minimal documentation changes that make the docs
match the fixed coordinator attribution. Return exact proposed edits (file, old text, new text), or a
reasoned "no change needed" per file.

State: STABLE freeze 2026-12-04T14:53:09Z; branch bug/2026-12-04-coordinator-attribution.

Verified behavior to document (decisions.md DEC-1..3, plans/001-fix.md):
- A request is coordinator usage only if its session is explicitly bound to the task, it has no
  agent_id, and query_source is exactly `sdk` (Claude Code main thread in SDK/stream-json mode, which
  the VS Code extension uses; also `claude -p`/SDK apps), exactly `repl_main_thread` (terminal), or
  starts with `repl_main_thread:` (terminal output-style variants; source evidence only, not observed).
- agent_id wins; `compact` → compaction; every other or missing label (e.g. generate_session_title,
  prompt_suggestion, hook_agent without agent_id, unknown) stays unattributed under its own label.
  Model, timing, cwd or missing agent_id alone never attribute.
- Coordinator rows are one per session and source label.
- These labels are undocumented Claude Code internals (official docs list only examples; `sdk` is
  not documented); identification relies on the installed 2.1.334/2.1.336 code; unknown future
  labels stay unattributed.
- Saved snapshots keep the scopes they were exported with; `--saved` shows old `unattributed | sdk`
  rows until a supported per-task re-export (which replaces rows for sessions still available
  locally). Historical snapshots were not refreshed by this fix.

Read: docs/AGENT_AUDIT.md (especially ~L256-262 "Requests without an agent ID or recognized
coordinator/compaction source stay unattributed"); grep docs/, README.md, AGENTS.md, CLAUDE.md,
.claude/ for "repl_main_thread", "coordinator", "unattributed" to find other statements.
Keep edits concise; do not document unverified behavior; no task-record edits.

Ownership: READ ONLY in this phase. You will be resumed to apply an approved draft later.

Return: proposed edits verbatim; files checked with no change needed; open questions.

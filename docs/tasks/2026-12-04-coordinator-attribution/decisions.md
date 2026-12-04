# Decisions

All entries are coordinator (agent) choices unless marked as user decisions.

## DEC-1 2026-12-04T14:44Z — Coordinator identification criterion
A request is coordinator usage only when its session is explicitly bound to the task, it has no
`agent_id`, and `query_source` is exactly `sdk`, exactly `repl_main_thread`, or begins with
`repl_main_thread:`. `compact` stays compaction. Every other label, and a missing label, stays
unattributed under its own label.
Reason: mirrors Claude Code's own "main" classification in the shipped 2.1.334/2.1.336 code; `sdk`
is set only by main-loop query submissions; side requests (title, suggestion, held turn, hooks,
web-fetch, cache warm, away summary) have distinct labels. Model, timing, working directory and the
absence of `agent_id` alone are never used. The output-style prefix is included because it is the
same CLI main-thread label in source (existing CLI attribution should keep working when an output
style is set); it is source evidence only, not observed capture — recorded as a limitation.
Limit: `sdk` means "main thread in SDK/headless mode" (VS Code, `claude -p`, SDK apps), not VS Code
specifically; within a bound session it is that session's main thread. Labels are undocumented
internals; unknown future labels remain unattributed (safe default).

## DEC-2 2026-12-04T14:44Z — One coordinator row per source label
Group coordinator requests by session **and** source label (e.g. `coordinator | sdk`,
`coordinator | repl_main_thread`) instead of one merged coordinator group.
Reason: a row's `query_source` and saved identity come from its first event in file order; merging
labels would make them nondeterministic. Per-label grouping keeps the existing row/CSV/saved schema
and scope set unchanged and preserves counts/totals (no redesign). Mixed labels in one session are
not expected in practice.

## DEC-3 2026-12-04T14:44Z — Saved snapshots are not reclassified or rewritten
Saved rows keep the scope they were written with; `--saved` and `aggregateSaved` do not reclassify
old `unattributed | sdk` rows. Historical committed snapshots (including the merged collector task)
are not refreshed in this task. A supported per-task re-export would show corrected attribution;
for the collector task it would also add requests captured after its snapshot, so it is left to an
explicit user decision. Reason: user constraint to preserve historical records and not silently
rewrite snapshots.

## DEC-4 2026-12-04T14:44Z — Routine fix, no plan critique
The fix is a classification-rule change within the existing scope set; no schema migration,
destructive operation or architecture change. Per the bug workflow, the coordinator's short plan is
used without a separate critique.

## DEC-5 2026-12-04T14:58:38Z — Dispositions of code review 001 (reviews/001-code.md)
- F1 docs do not define coordinator evidence — **accept**: applied through the D009 draft with
  coordinator corrections (repl_main_thread is source/test evidence, not observed capture; refreshed
  snapshots can mix pre-fix and post-fix rows for sessions without local observations; older-code
  snapshots elsewhere stay as exported).
- F2 combining a pre-fix and a post-fix snapshot of the same session would double count — **accept as
  documentation**: no supported path does this (`exportSaved` reads one snapshot per task; refresh
  drops local-session rows first). One docs sentence; no code change (smallest compatible approach).
- F3 Markdown rows do not show `query_source` — **defer**: pre-existing presentation behavior that
  equally affects unattributed rows; JSON and CSV carry the label and totals stay consistent. Not
  needed to fix this bug; a summary-format change would broaden scope.
- F4 test nits (agent precedence only pinned against `sdk`; no case-variant near-miss) — **defer**:
  precedence is evaluated before any label (D004 mutation showed L420 catches broken precedence);
  comparison is case-sensitive by construction. Optional hardening, not a gap in the regression.

## DEC-6 2026-12-04T15:02:13Z — Dispositions of gate review 002 (reviews/002-code-gate.md)
Gate closed with no blockers. Optional docs accuracy findings G1–G3 are all **accepted** as one
prose-only repair (repair round 1 of 2) by the docs owner W-docs: G1 refer to the full refusal rules
instead of naming one condition; G2 note that a re-export also includes later local requests of the
session, so totals can change for non-attribution reasons; G3 Evidence column distinguishes VS Code
(observed) from `claude -p`/SDK apps (source only). Reason: cheap, improves accuracy of the
documented evidence the user asked for; no code or test change.

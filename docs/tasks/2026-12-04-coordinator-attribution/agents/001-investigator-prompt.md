Assignment: D001, dayflow-bug-investigator, logical worker W-investigator, new, phase Diagnose (group G1, parallel with D002 docs research)

Goal and done condition: Reproduce and establish the root cause of missing coordinator attribution
for VS Code extension sessions in workflow audit reports, and define the evidence sufficient to
identify a coordinator request. Done = verdict CONFIRMED / NOT A BUG / BLOCKED with concrete evidence.
Do not fix production code.

State: branch bug/2026-12-04-coordinator-attribution, base origin/main b31ce85, clean except the
untracked task record docs/tasks/2026-12-04-coordinator-attribution/.

Report (verbatim in docs/tasks/2026-12-04-coordinator-attribution/prompts/001.md — read it):
VS Code requests carry query_source="sdk" and no agent_id and are reported as unattributed.
Classifier: tools/workflow/audit-report.mjs aggregate() ~L170-174 (agent_id > repl_main_thread >
compact > unattributed). Acceptance observed "sdk" (Opus) and "generate_session_title" (Haiku);
earlier reports had "prompt_suggestion". These starting observations are not proof that every "sdk"
request is coordinator work.

Investigate:
1. Trace normalization (tools/workflow/agent-audit.mjs normalizeOtlp / sanitizeEvent allowlist):
   which OTLP attributes survive; is anything that could distinguish coordinator requests discarded?
2. Session registration/binding and saved-report handling in audit-report.mjs (incl. validation of
   saved rows ~L480-545 and re-export identity) — what would a scope change affect?
3. Actual captured evidence, READ ONLY: %LOCALAPPDATA%\Dayflow\agent-audit (collector store) and
   the checkout .dayflow/agent-audit. Count api_request events by query_source × agent_id presence ×
   model for VS Code sessions (including this task's bound session e8bfb1b4-70c1-4396-9c57-7ae86b818355)
   and the committed metrics under docs/tasks/*/metrics/. Report only aggregated metadata.
4. Verify query_source semantics from the installed Claude Code 2.1.334 code (CLI and/or the VS Code
   extension bundle under ~/.vscode/extensions/anthropic.claude-code-*): which code paths emit
   querySource "sdk" vs "repl_main_thread", and whether any non-main-loop request (title, suggestion,
   hooks, tools, background) can also use "sdk". Cite file + search string, not long excerpts.
5. Run the existing report on real data in a scratch output location only if it does not write task
   snapshots (do not run a task export into docs/tasks/*); otherwise compute by script.

Ownership: READ ONLY. Never modify, move or delete collector install/settings/process/data, ~/.claude
settings, historical snapshots, or repository files. Scratch scripts/output only under
C:\Users\mmiha\AppData\Local\Temp\claude\s\355658740379\scratchpad. Do not print prompt contents,
credentials or tokens from headers/settings.

Checks: diagnostic commands only; you may run `node --test tools/workflow/agent-audit.test.mjs`.

Return: verdict; root cause with file:line; evidence table (aggregated); query_source semantics with
source citations; proposed coordinator identification criterion and its limits (what stays
unattributed and why); impact on saved snapshots/re-export; suggested minimal RED regression cases
(which test file, which assertions); open gaps.

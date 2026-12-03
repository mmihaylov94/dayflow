# Implementation plan

Author: Codex coordinator. 2026-12-03. Scope: the existing workflow checkout, local changes only.
This task was not invoked through the full Claude workflow; no Claude planner/critic run is claimed.

1. Read current skills, agents, launcher, audit and official Claude resume behavior.
2. Define a shared execution protocol: actual-ID resume, bounded parallel groups, file/check ownership,
   stable verification snapshots, compact first/delta assignments and append-only dispatch history.
3. Apply it to feature/bug entrypoints and role definitions, preserving models, independence, RED
   diagnosis, repair limits, branch rules and delivery gates. Keep docs drafting read-only during checks.
4. Keep telemetry truthful: coordinator logs resumed messages; lifecycle/request measurements remain
   separate. Do not invent missing token/call/timing history or change raw telemetry formats.
5. Require the execution guide in startup/config checks and cover missing-guide refusal.
6. Run workflow/audit tests and validator; review diffs, links and scheduling/recovery scenarios.
   Record actual results and limits. Leave changes uncommitted unless publication is requested.

Acceptance: same-task follow-ups explicitly resume their role instances; independent work dispatches
before waiting; shared writers/checks cannot race; every dispatch/resume remains auditable; failed or
pending checks and unknown capture cannot become successful gates. No Dayflow app changes.

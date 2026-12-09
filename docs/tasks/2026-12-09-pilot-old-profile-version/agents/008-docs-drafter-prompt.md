# Docs drafter brief (D008, W-docs, DRAFT mode, read-only)

Task docs/tasks/2026-12-09-pilot-old-profile-version, repo root C:/Users/mmiha/Programming/dfp-old.
Snapshot fingerprint a0a9396e9d87b309804896d229cad42f888feefb021f30fcccb32f4d0cf0d1a4. The implementer already edited README.md, docs/ARCHITECTURE.md,
docs/DECISIONS.md, docs/DESIGN.md, docs/V1_SPEC.md and docs/task-flow-prototype.html (see `git diff`).
Request: prompts/001.md ("Update the docs that describe the Profile page"). Plan: plans/002-plan.md.

In DRAFT mode, inspect the final code behavior and all docs that describe the Profile page (grep README.md,
AGENTS.md and docs/ for Profile / Log out), and return an exact proposed patch (old/new text) only for
remaining inaccuracies or omissions. Specifically decide, with reasons, whether the decision-range
summaries ("D-70 to D-73", "D-37 to D-73") in AGENTS.md, README.md line ~5 and docs/ROADMAP.md should cite
D-75 (check whether D-74 was added there; follow existing practice). Do not claim manual device
acceptance or CI as done: they are pending. If nothing needs changing, say so explicitly. Do not edit files.

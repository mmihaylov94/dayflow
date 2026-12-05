Assignment: D011, dayflow-implementer, W-impl, resume (after D007), repair round 1
Goal and done condition: Fix the accepted code-review findings in your files. Done when each item below is resolved and JSON still parses.
State: branch feat/2026-12-05-reusable-config-contract, base 53f6178, WRITING (S1 superseded). Coordinator is concurrently editing only docs/WORKFLOW_PLATFORM_ROADMAP.md and README.md.
Decisions (binding): decisions.md D-06 (all accepted). R1 supersedes D-04 F5's warning for the unreadable case.
Read: agents/009-reviewer-result.md findings 1, 2, 4–11 (file:line evidence there); .claude/skills/dayflow-ci/SKILL.md lines ~20–30 for R1.
Delta since your last assignment:
- R1: when GitHub's required set cannot be read, readiness is blocked (stay draft, explain the gap); "no CI configured" only when access establishes it. Keep the declared-not-required drift warning. Update contract §9/CI readiness and any example text.
- R2: PowerShell rendering `Set-Location -LiteralPath '<abs cwd>' -ErrorAction Stop; & '<a0>' …`; add load-time check: every resolved cwd is an existing directory (also prerequisite for realpath containment).
- R4: replace hardcoded origin with <repository.remote> (HEAD default; `<remote>/` branch-name refusal).
- R5: §10 — credential-shaped values recorded as <redacted> in effective settings and applied_overrides.
- R6: §4 — today task.json cannot distinguish an explicit launch argument from a default; step 5 records raw launch arguments (add to §13 sequence); user-instruction evidence = prompt or clarification record.
- R7: Dayflow example docs[] add docs/WORKFLOW_AUDIT_RECORDS.md and docs/AGENT_AUDIT.md under the full-workflow condition (cite AGENTS.md); update the mapping row if needed.
- R8: shared-rule wording "cannot be raised or removed; tasks may narrow them (§4)".
- R9: add \u007f to the schema path pattern's rejected characters.
- R10 (your parts): example (j) uses the configured bug prefix wording, not hardcoded "bug/"; catalogue `{}` default belongs to the commands map.
- R11: one sentence in the format rationale: duplicate-key detection needs a small hand-written scanner in step 5; JSON is still simpler than YAML/TOML.
- Add a one-line note to the contract's critique/review dispositions section linking decisions.md D-06.
Ownership: docs/WORKFLOW_CONFIG_CONTRACT.md; docs/workflow-config/project-config.v1.schema.json; docs/workflow-config/examples/dayflow.example.json; docs/workflow-config/examples/hypothetical-notes-cli.example.json. Not VALIDATION_CASES.md, roadmap, README or audit files.
Dependencies: test writer D012 follows you (updates cases Q-05, S-05, S-07, S-10/S-11 order, missing-cwd case, reruns checks).
Checks: `node -e` JSON.parse on your JSON files only.
Return: outcome; changed paths; one line per finding; checks run; anything the test writer must know (changed IDs, fields, rules).

# Verification snapshot S1 (stable verification wave)

Recording note: written after reviewer D009 returned. The coordinator's earlier attempt to write this file failed silently (a preceding `sed` command in the same shell chain errored, so the write never ran), and the S1 checkpoint referred to it in its summary text. Reviewer finding 3 reported the missing file. The observations below are those the coordinator made at freeze time (same shell session, before D009/D010 were dispatched); content has not changed since (manifest compare below).

Frozen by the coordinator after writers joined (D004/D007 implementer, D005/D006/D008 test writer). No non-audit writer was active.

- Branch feat/2026-12-05-reusable-config-contract; base 53f6178 (HEAD; nothing committed yet).
- Fingerprint: `8e2c28ed07f5daee915913e219ef9e384797cf28862cba238a80b8b63804c61e`; content manifest: [002-content.json](002-content.json) (`node tools/workflow/fingerprint.mjs --manifest`).
- Changed/new non-audit files: docs/WORKFLOW_CONFIG_CONTRACT.md (new), docs/workflow-config/VALIDATION_CASES.md (new), docs/workflow-config/project-config.v1.schema.json (new), docs/workflow-config/examples/dayflow.example.json (new), docs/workflow-config/examples/hypothetical-notes-cli.example.json (new), docs/WORKFLOW_PLATFORM_ROADMAP.md and docs/AGENT_AUDIT.md (step 2 closeout import, modified), docs/tasks/2026-12-05-step2-closeout/closeout.md (closeout import, new).

## Check route for S1 (one route)

Scratch validation by the test writer (D008), executed on this exact content and reused as S1's check evidence (WORKFLOW_EXECUTION.md: an integration check may serve as verification when its before/after fingerprint shows stable source):

1. `node tools/workflow/fingerprint.mjs --manifest > .dayflow/config-contract/manifest-before.json` → exit 0, fingerprint 8e2c28ed…c61e.
2. `node .dayflow/config-contract/check.mjs > .dayflow/config-contract/run-002.txt 2>&1` → exit 0, **164 pass, 0 fail, 8 note**. Output preserved as [003-scratch-run-002.txt](003-scratch-run-002.txt) (one local path redacted: user profile directory).
3. `node tools/workflow/fingerprint.mjs --compare .dayflow/config-contract/manifest-before.json` → exit 0, unchanged.
4. Coordinator: `node tools/workflow/fingerprint.mjs --compare .dayflow/config-contract/manifest-before.json` after saving 002-content.json → exit 0, `unchanged: true`, same fingerprint.

Environment: Windows 11, Node v26.13.1 (CI uses Node 22; the scratch run is design-validation evidence, not CI). The check script is ignored scratch, deliberately not committed (plan decision: no committed parse test or partial loader); its LF-normalised sha256 is `3aa361de1bc986839192706fcf5f4f1d911692e37188672e6fff2ae91d1f730a`.

Checked-file LF sha256 at S1: contract 9610a9a10857be7b…302e; VALIDATION_CASES 9f2ee4a42f782630…d205; schema 3893008a0afb33a5…d35a; Dayflow example 20964ee1002ec6e1…3e42; hypothetical example 0192e6e4f2351d85…875f.

## Coordinator git checks on S1

- AC9: `git status --short -- tools .claude .github apps package.json` → empty (no changes).
- AC7: `git status --short -- docs/tasks` shows only this task and docs/tasks/2026-12-05-step2-closeout/; the three closeout files equal their prepared hashes (WORKFLOW_PLATFORM_ROADMAP bc92d6c1…, AGENT_AUDIT 64dff5cf…, closeout.md fcbce8b4…; see 001-step2-closeout-import.md).
- AC4: `grep -rn "example.json\|workflow-config" tools .claude .github` → no matches.

Not run, with reason: Workflow tooling node tests/validator and Android build — no tooling, instruction or app file changed; the three required CI checks run on the PR head. No device check (no UI).

S1 is superseded by the repair snapshot; see later evidence.

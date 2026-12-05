<!-- Coordinator note: actual docs-updater report (runtime ID a67fac05292c5ae67), saved verbatim from the task notification. Reported usage: 20138 subagent tokens, 4 tool uses, 16087 ms. -->

**Outcome.** I propose edits to two files: the roadmap, in five hunks, and README.md, in one line. CLAUDE.md and AGENTS.md need no change. I edited nothing and ran no commands.

## 1. docs/WORKFLOW_PLATFORM_ROADMAP.md

**Hunk A: status line (line 4).** The step 1 and 2 closeout wording is kept. "Next: step 3" becomes the step 3 status plus "next: step 4".

Old:
```
Status: steps 1 and 2 closed for progression. The remaining support limitations have explicit follow-up gates below; they are not reported as fixed or verified. Next: step 3, the reusable project configuration contract.
```
New:
```
Status: steps 1 and 2 closed for progression. The remaining support limitations have explicit follow-up gates below; they are not reported as fixed or verified. Step 3: contract designed; not implemented (no workflow tool reads it). Next: step 4, create the dedicated repository.
```

**Hunk B: completion note under step 3.** Insert it after the step 3 paragraph. The old text is the unique anchor, and the new text keeps it intact and appends the note.

Old:
```
Define precedence between shared defaults, project settings and explicit task instructions.

4. **Create the dedicated repository.**
```
New:
```
Define precedence between shared defaults, project settings and explicit task instructions.

   *Design recorded 2026-12-05; not implemented.* The [configuration contract](WORKFLOW_CONFIG_CONTRACT.md), its schema, inactive examples and validation cases are a design only. No launcher, recorder, validator, skill or CI check reads a project configuration file yet. Loader, validator, active project file and consumer migration belong to steps 4–5. Task audit: [2026-12-05-reusable-config-contract](tasks/2026-12-05-reusable-config-contract/).

4. **Create the dedicated repository.**
```

**Hunk C: F-01 row.** Only the acceptance-evidence cell changes. The final sentence of the cell is the unique anchor.

Old:
```
Preserve partial telemetry and report coordinator share and repeated checks without claiming controlled savings. |
| F-02 |
```
New:
```
Preserve partial telemetry and report coordinator share and repeated checks without claiming controlled savings. Status: the step 3 configuration-contract run supplied the live evidence (see its [task audit](tasks/2026-12-05-reusable-config-contract/)); owner acceptance is pending, so the item is not closed. |
| F-02 |
```
Row F-02 stays untouched. The old text includes only its ID so the match is unique.

**Hunk D: Current implementation references.** Append a design-labelled entry.

Old:
```
- [Latest workflow improvement audit](tasks/2026-12-04-workflow-audit-efficiency/verification.md)
```
New:
```
- [Latest workflow improvement audit](tasks/2026-12-04-workflow-audit-efficiency/verification.md)
- [Workflow project configuration contract](WORKFLOW_CONFIG_CONTRACT.md) (design only; not implemented)
```

F-02 to F-05 and the line 97 sentence are untouched. The contract's own wording backs the "design only; not implemented" label.

## 2. README.md

A documentation table exists at lines 21–36. I propose one row, inserted after the workflow platform roadmap row (line 31). The roadmap row is the unique anchor.

Old:
```
| [Workflow platform roadmap](docs/WORKFLOW_PLATFORM_ROADMAP.md) | Ordered plan for validation, generalization, packaging and central PostgreSQL audit logging |
```
New:
```
| [Workflow platform roadmap](docs/WORKFLOW_PLATFORM_ROADMAP.md) | Ordered plan for validation, generalization, packaging and central PostgreSQL audit logging |
| [Workflow configuration contract](docs/WORKFLOW_CONFIG_CONTRACT.md) | Design only, not implemented: reusable project configuration format, schema, examples and validation cases |
```

## 3. AGENTS.md and CLAUDE.md: no change

No behaviour, command or scope changed. The contract is design only, and the roadmap and README links are enough for discovery. Adding it to either file would risk implying it is active. Keeping both files unchanged also keeps them consistent with each other.

## Unconfirmed

- I did not open the rest of docs/WORKFLOW_CONFIG_CONTRACT.md. The status wording comes only from its first 20 lines, and I did not confirm that the schema, example and VALIDATION_CASES paths exist.
- I did not read AGENTS.md. The no-change call rests on the brief and the CLAUDE.md text supplied in context.
- README lines 5 and 46 were omitted as long matches, so I did not check whether they mention workflow docs that also need the link.
- The task audit directory link assumes the directory will exist at delivery. It is currently untracked.

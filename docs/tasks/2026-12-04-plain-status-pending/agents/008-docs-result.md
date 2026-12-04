Findings: the two target files need edits. README.md, docs/CLAUDE_WORKFLOW.md, AGENTS.md and CLAUDE.md have no plain-status mention. A grep for "pending" and "plain status" turned up only unrelated hits. This is a READ ONLY draft, so I changed no files.

**1. docs/AGENT_AUDIT.md, lines 121-122**

Old:
```
changed keys by name. While an update is pending, `telemetry status` and `status --json` report
`record_pending` with a warning; the plain `status` summary line does not show it. Managed settings
```
New:
```
changed keys by name. While an update is pending, `telemetry status` and `status --json` report
`record_pending` with a warning, and plain `status` prints a warning line after the `Telemetry:` line
(rerun telemetry setup or telemetry revert). Managed settings
```
This file doesn't describe installed-copy behavior here, so I left out the reinstall note. If you want it, append this sentence after "telemetry revert).": "An installed collector copy shows it only after the owner reinstalls it." That part is a proposal. I haven't verified it against the code or any installation docs.

**2. docs/WORKFLOW_PLATFORM_ROADMAP.md, line 24**

Old:
```
The collector recovery and stale-warning bugs are already fixed; the remaining collector display issue is the omitted pending-configuration warning in plain status output. Resolve
```
New:
```
The collector recovery, stale-warning and plain-status pending-configuration display bugs are fixed in the repository. Resolve
```
This edit touches only that clause. It doesn't mark item 1 or the other item 2 gaps complete.

**Line 4 is a conflict you need to decide on.** It reads "Next: validate the updated bug workflow on the collector display issue. Item 1 remains partial until that bug run is reviewed." The collector display issue is the bug this task fixes, so the bug-run validation covers it. That line probably becomes true to the task only after the bug run is reviewed and delivered, which is the coordinator's call. I'd leave it unchanged until then, and I did not propose a patch for it.

**Other stale mentions:** none outside docs/tasks/*, which I left alone as historical.

**Uncertainty:** I wrote the warning's wording as a paraphrase, not the exact string. I didn't inspect collector.mjs or the diff, only the brief, so check the paraphrase against the brief's exact line if you want it quoted.

# D007 result — dayflow-implementer W-impl-B (spikes S1/S2, stopped at J0)

Runtime ID a8ae73b3c78319f62. Completed 2026-12-04 (runtime-reported duration 1019578 ms, 38 tool uses;
Agent-result subagent_tokens 101857 is a final-request figure). Saved verbatim; harness HTML escapes
restored. Harness note: output matched an instruction-shaped pattern (settings-json); treated as data.

---

## D007 / W-impl-B: spikes S1 and S2 finished, stopped at J0

**Answer for O1:** RestartOnFailure did not relaunch the task in any of the 6 cases, so it does not cover F-b. Keep the supervisor. If F-b still needs cover, the only mechanism that worked was a 5-minute repetition with `IgnoreNew`. One question needs your decision first (point 3 below).

No blocker. Both hidden launchers work. I did not start `collector.mjs`.

### Environment and elevation
- Account `MIHAILHP\mmiha`, Windows 11 10.0.26300, Node v26.13.1 (`C:\nvm4w\nodejs\node.exe`, a link into `%LOCALAPPDATA%\nvm\v26.13.1`).
- **Not elevated.** `whoami /groups` shows `Medium Mandatory Level (S-1-16-8192)`. `BUILTIN\Administrators` is "Group used for deny only", and `IsInRole(Administrator)` is False.
- So this is an admin account running without elevation, not a standard user. Results that depend on permissions (the folder probe) are not proven for a standard user.
- Ports: the worker bound only to `127.0.0.1:0`, which gave 53730–56915. 4319 and 4320 were never used; 4319 stayed listening throughout (PID 6984).

### Task XML used for every test task
Built by `taskXml` in `tools/workflow/collector-windows.mjs` and written as UTF-16LE with a BOM. Command: `schtasks /Create /TN DayflowTest-<uuid> /XML <file> /F`.
- **Trigger:** `LogonTrigger`, with `EndBoundary` = now+90 min and `UserId`.
- **Principal:** `InteractiveToken`, `LeastPrivilege`.
- **Settings:** `IgnoreNew`, `ExecutionTimeLimit PT0S`, `DeleteExpiredTaskAfter PT0S`, both battery settings false, `StartWhenAvailable`, `RestartOnFailure` with `Interval PT1M` and `Count 3`.
- **Stored back as:** `PT0S` kept as is. `EndBoundary 2026-12-04T08:07:01Z` became `10:07:01+02:00`. The principal became the user's SID.

### S1 results
| Question | Result |
|---|---|
| `DeleteExpiredTaskAfter PT0S` | Accepted and stored unchanged; no fallback needed |
| Task folder as non-elevated | **Works**: `\DayflowTest-b6e3ea90-…\Probe` was created. Deleting the task leaves the empty folder. Removed by hand with COM `Schedule.Service` → `GetFolder('\').DeleteFolder('DayflowTest-b6e3ea90-1adb-4d68-a754-eda3c9fbc509',0)`; a re-check found it gone |
| Window detection | Works. A PowerShell script (`EnumWindows`, `IsWindowVisible`, `GetWindowThreadProcessId`) polled every 200 ms for 5 s, 25 polls, recording handle, PID and process name only, no titles. Control test (`node.exe` run directly by the task) found 2 new windows, `node` and `WindowsTerminal`, at about 450 ms |
| `conhost.exe --headless node …` | No new window. Task `Running`; the tree is conhost → node. A second `/Run` was refused by `IgnoreNew` (Last Result `-2147020576` = `0x800710E0`), and there was still exactly 1 node |
| `wscript.exe //B //Nologo launcher.js` (`Run(cmd,0,true)`) | Same: no new window, waits for node, `IgnoreNew` holds, 1 node |
| `process.stdout.isTTY` | True under both launchers |

### S2 results
Observation window: 200 s, with `RestartOnFailure PT1M ×3`.

| Launcher / failure | Relaunches | Last Result |
|---|---|---|
| conhost, node exits 1 | 0 | **0** (conhost does not pass on node's exit code) |
| conhost, `taskkill /F` on node | 0 | 0 |
| conhost, `taskkill /F /T` on conhost | 0 | 1 |
| wscript, node exits 1 | 0 | 1 |
| wscript, `taskkill /F` on node | 0 | 1 |
| wscript, `taskkill /F /T` on wscript | 0 | 1 |

Even with Last Result = 1, RestartOnFailure never fired.

**Repetition alternative** (conhost; `rep.mjs`). I added a `TimeTrigger` with `StartBoundary` now+30 s, `Repetition Interval PT5M`, `StopAtDurationEnd false`, and the same `EndBoundary`:
- The trigger started both tasks.
- For the kill case, I ran `taskkill /F /T` on the launcher at +38.6 s. The task was relaunched at +334 s, **294.3 s after the kill**. It follows the 5-minute schedule, not the time of the kill, so the gap can be up to 5 minutes.
- The task left running got exactly 1 start through the +334 s repetition, so `IgnoreNew` blocked a duplicate.

### Findings that affect the plan (need a decision)
1. **`schtasks /End` kills only the launcher (conhost or wscript), and node keeps running.** This happened in every `/End` test, and in one case conhost also survived for a moment. The stop sequence's step 4 fallback (002 §4) would leave the supervisor running. The fallback should be `taskkill /F /T /PID <supervisor pid from instance.lock>`.
2. While a 5-minute repetition is active, the task's normal Last Result will be `0x800710E0` (the `IgnoreNew` refusal). `status` must not treat it as a failure.
3. **Repetition on a `LogonTrigger` only starts after a sign-in.** After `install` or `start` (`/Run`), nothing would cover F-b until the next sign-in. Covering it needs a second trigger, as in the spike: `TimeTrigger(StartBoundary = install time, Repetition PT5M)` alongside the `LogonTrigger`. That adds a `startBoundary` field to `taskXml`, which is an interface change. My current `taskXml` puts the `Repetition` on the `LogonTrigger`; I will change it once you decide.
4. conhost hides node's exit code from Task Scheduler. That only matters for diagnostics, because RestartOnFailure is not used.

### Recommendations
- **Launcher:** `conhost.exe --headless`. It is simpler (no generated file) and has no `%` problem. wscript is a working fallback that also passes on exit codes.
- **Task name:** root-level `DayflowTokenCollector`. The folder works here, but it leaves an empty folder that only COM can remove, and whether a standard user can create it is unverified. `Dayflow\TokenCollector` is still possible if you prefer it.
- **Restart:** keep the supervisor (O1). For F-b, use the 5-minute repetition with `IgnoreNew`, with the trigger choice from point 3. Drop RestartOnFailure.

### File I own
`tools/workflow/collector-windows.mjs` (new) contains only `quoteArg`, `commandLine`, `taskXml` and `hiddenLauncher`. It differs from plan §5 in these ways (please tell W-tests):
- `taskXml` takes a `taskName` argument, because the `DayflowTest-` end-boundary rule needs the name.
- `taskXml` takes an optional `restart.count` (default 3, range 1–255).
- `taskXml` throws if `deleteExpiredTaskAfter` is given without `endBoundary`.
- `hiddenLauncher` takes `launcherPath` (required for wscript) and `systemRoot`.
- `hiddenLauncher` throws for wscript when the command line contains `%`, because `WshShell.Run` would expand it.
- `quoteArg` and `commandLine` are extra exports.

### Checks
- `node --check tools/workflow/collector-windows.mjs` passed, and so did `node --check` on all spike scripts.
- I also ran a quoting and escaping smoke script (`smoke.mjs`): spaces, `&` and quotes came out right, and a `DayflowTest-` task without `endBoundary` throws as intended.

No other checks were run, no Gradle, and nothing in the repo was tested.

### Cleanup evidence
- Every run swept `DayflowTest-*` tasks before and after.
- Final `schtasks /Query /FO CSV /NH | grep -i dayflow`: no output, exit code 1 (out of 309 lines).
- Task folders named `Dayflow*`: 0.
- Leftover spike node, conhost or wscript processes: none.
- `%LOCALAPPDATA%\Dayflow`: absent.
- I did not touch `~/.claude/settings.json`, but I took no hash before or after.
- Leftover nodes from the `/End` tests were killed only after matching their command line to the run's ID.

### Notes for the task record
All scripts are in the scratchpad, not the repo; logs are under `runs\`:
- `C:\Users\mmiha\AppData\Local\Temp\claude\s\012134097605\scratchpad\spike\spike.mjs`
- `C:\Users\mmiha\AppData\Local\Temp\claude\s\012134097605\scratchpad\spike\rep.mjs`
- `C:\Users\mmiha\AppData\Local\Temp\claude\s\012134097605\scratchpad\spike\worker.mjs`
- `C:\Users\mmiha\AppData\Local\Temp\claude\s\012134097605\scratchpad\spike\winsnap.ps1`
- `C:\Users\mmiha\AppData\Local\Temp\claude\s\012134097605\scratchpad\spike\smoke.mjs`
- `C:\Users\mmiha\AppData\Local\Temp\claude\s\012134097605\scratchpad\spike\runs\`

Spike tasks ran from about 06:37Z to 06:50Z. I'm stopping here and waiting for the O1, trigger, task-name and stop-fallback decisions before starting the collector work.

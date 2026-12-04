# Clarifications

## Batch 1 — asked 2026-12-04T06:08Z via AskUserQuestion (status: pending)

Source: plans/001-draft.md section 7. Draft Q1 (registration granularity) was not asked; it is
recorded as an agent choice in decisions.md because the request already asks for one collector
covering registered projects and worktrees. Port and retention defaults are also agent choices.

Exact questions and options as sent:

1. "Which projects should the background collector be able to attribute? (Telemetry carries no project path, so attribution comes from project hooks.)"
   - "Projects with Dayflow hooks (Recommended)" — Only repositories whose checked-in .claude/settings.json runs the Dayflow audit hooks; `register` warns otherwise. Your user-level hooks stay untouched.
   - "Add a user-level hook" — The telemetry setup also installs a user-level SessionStart hook so any registered repository works, even without checked-in hooks. Wider change to your real user settings.
2. "When you uninstall the collector, what should happen to the telemetry keys that `telemetry setup` wrote into ~/.claude/settings.json?"
   - "Revert them too (Recommended)" — Uninstall restores only keys still holding the values setup wrote, lists what it changed, and leaves drifted keys alone with a warning.
   - "Leave settings, warn" — Uninstall touches only the scheduled task and install folder; Claude keeps exporting to a closed port until you run `telemetry revert`.
3. "What should `stop` mean for the scheduled collector?"
   - "Stopped until start (Recommended)" — Stops the process and disables the task, so it stays off across sign-ins until `start` re-enables it.
   - "Stopped this sign-in only" — Stops the process; it comes back at next sign-in. The 5-minute relaunch trigger is suppressed until then.

Answers (status: answered 2026-12-04T06:09:12Z, actual user selections via AskUserQuestion):

1. "Projects with Dayflow hooks (Recommended)"
2. "Revert them too (Recommended)"
3. "Stopped until start (Recommended)"

No free-text notes were supplied.

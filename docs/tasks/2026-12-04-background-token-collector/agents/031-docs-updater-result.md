D031 result — W-docs (a052bf2cfc13c579d). Saved from the task notification text. Runtime 11572 ms, 4 tool uses, subagent_tokens 90526 (as reported by the notification).

Draft only: I edited nothing. The change is one paragraph in `docs/AGENT_AUDIT.md`.

**Scope.** `README.md` and `docs/CLAUDE_WORKFLOW.md` have no text about the setup record or revert, so they need no change. In `docs/AGENT_AUDIT.md`, the only other mention is the `telemetry revert --settings <that path>` instruction for a record that names another settings file. That text is still correct. The command table line 60 and the Limits line about `stop` also stay as they are.

**Edit to `docs/AGENT_AUDIT.md`, lines 117–120 ("Telemetry settings and the opt-out").**

Old:
```
No byte backup of `settings.json` is made. Setup keeps a record of the keys it added and their values;
`telemetry revert` and `uninstall` remove only keys that still hold the recorded value and report
changed keys by name. Managed settings are checked only at a known path, so `status` may show
`effective=unknown`.
```

New:
```
No byte backup of `settings.json` is made. Setup keeps a record of the keys it added and the values
it wrote, including earlier values it replaced during an update. The record is written before the
settings file is changed, so a failed or interrupted setup can be rerun or reverted safely.
`telemetry revert` and `uninstall` remove only keys that still hold a value setup wrote and report
changed keys by name. `telemetry status` warns if a setup update is still pending. Managed settings
are checked only at a known path, so `status` may show `effective=unknown`.
```

**Caveats.**
- I wrote this from your design summary. `claude-settings.mjs` doesn't contain the `previous` and pending logic yet, so I couldn't check it against the code.
- Before applying, confirm the exact pending warning behaviour of `telemetry status`. If it does not warn, drop that sentence.

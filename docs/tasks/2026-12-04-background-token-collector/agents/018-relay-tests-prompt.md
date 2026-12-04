Coordinator relay (D014 W-impl-A finished; facts that differ from or refine contract 014):
- diagnostics({ registeredEvents = false }): default registered_events is null; true → counted by directory listing. /health store.registered_events will be null unless W-impl-B changes it (told to keep /health cached; status may request the count).
- Tombstone name is sessions/.sweep-<digest>.<uuid> (digest = the session's directory hash), not .sweep-<uuid>. A leftover tombstone found by the next sweep is restored if it contains session.json (merged into the original dir if that name was recreated), else deleted. Tombstones are never counted as sessions — a pre-created tombstone fixture is a valid deterministic seam.
- SETTINGS_DIR_MISSING message contains "Start Claude once or pass --settings" (capital S). RECORD_MISMATCH message contains `telemetry revert --settings <path>`. CLAUDE_CONFIG_DIR warning never prints the variable's value.
- bind: unreadable store now → legacy bind + warning (exit 0) instead of exit 1. Pre-bind SESSION_CONFLICT still exit 1, nothing bound. Race (conflict appearing after binding) → stderr note, exit 1.
No reply needed; reflect these in your tests and report.

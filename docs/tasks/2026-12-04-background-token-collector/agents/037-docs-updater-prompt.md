D037 — W-docs (RESUME). Apply your D031 draft to docs/AGENT_AUDIT.md (the "No byte backup…" paragraph only), with these corrections to match the reviewed behavior:
- The earlier values are kept only while an update is pending (between writing the record and finishing the settings replacement), not permanently: e.g. "Setup keeps a record of the keys it added and the values it wrote. During an update the record is written first and also keeps the values being replaced, so a failed or interrupted setup can be rerun or reverted safely; rerunning setup completes it."
- "`telemetry revert` and `uninstall` remove only keys that still hold a value setup wrote …"
- Pending state: `telemetry status` and `status --json` report `record_pending` with a warning; the plain `status` summary line does not show it.
Keep the rest of the paragraph (managed settings / effective=unknown). Edit nothing else. Return the exact diff.

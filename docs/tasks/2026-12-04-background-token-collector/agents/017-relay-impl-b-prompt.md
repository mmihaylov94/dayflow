Coordinator relay (D014 W-impl-A finished; interface facts for your R2 work):
- audit-store diagnostics() now takes { registeredEvents = false }; by default store.registered_events is null (no per-file stats). collector.mjs:279 passes diagnostics() through, so /health store.registered_events becomes null. If status should show that count, call diagnostics({ registeredEvents: true }) there (status only, not per /health request).
- sweep() still returns only removal counts. For the cached unknown_sessions, call diagnostics() once at startup and once after each sweep (it now stats only unknown sessions) and serve the cached value from /health.
- Sweep tombstones are named sessions/.sweep-<digest>.<uuid> and never counted as sessions.
No reply needed; include how you used this in your final report.

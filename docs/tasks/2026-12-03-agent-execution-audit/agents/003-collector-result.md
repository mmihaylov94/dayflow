Implemented only tools/workflow/agent-audit.mjs.

- Sanitized lifecycle hooks, session binding, loopback OTLP token collection, serve/env/run/bind/hook commands.
- Requested/configured settings separate from observed model/effort.
- Agent-result final-request totals, financial/content/identity fields discarded.
- Atomic events and immutable bindings; escaping/symlink paths refused.
- Missing values preserved; malformed stored records surfaced.

Syntax and real loopback smoke passed. Test writer found a POSIX containment error before final validation; implementer corrected it. Coordinator aligned task-ID validation with the report helper.

Assignment: D011, dayflow-docs-updater, W-docs, RESUME of D010, phase Document (coordinator review of applied delta)

Goal and done condition: One wording correction in docs/AGENT_AUDIT.md; report the exact diff of that line.

Delta: Coordinator reviewed your applied diff — accepted except one inaccuracy. The official
monitoring docs do list `repl_main_thread` and `compact` as example `query_source` values, so
"These labels are undocumented Claude Code internals (the official docs list only examples, not
`sdk`)." overstates it. Replace that sentence with:
"The official docs give only example `query_source` values (such as `repl_main_thread` and
`compact`); `sdk`, the output-style variants and the side labels are undocumented internals."
Keep the following sentence ("They were checked against Claude Code 2.1.334 ...") unchanged.

Ownership: write ONLY docs/AGENT_AUDIT.md. Checks: NO COMMANDS.

Return: exact old/new text applied.

# Decisions

- User: complete agreed steps 1 and 2 before the collector fix; publish separate design/workflow commits in one PR.
- Agent: preserve the HTML as exploratory history and make DESIGN.md authoritative; do not redesign the app in this task.
- Agent: keep role models/efforts and maxTurns unchanged. Limit the critic's investigation instructions to 12 initial read/search calls and one justified five-call continuation. This is a behavioral instruction, not a runtime guarantee.
- Agent: existing complete drafts may become final by reference when no material information changed; independent critique remains mandatory for features.
- Agent: require open_items for newly written delivery events; accept missing fields in old immutable records and label them unreconciled. Never infer gates passed or automatically erase old items.
- Agent: retain full prompts/results but use concise indexes and handoffs. Late token capture remains provisional; post-session exports need not create another audit-only commit.
- Execution: Codex handled this request directly. No Claude workers or new Claude token measurements were invoked. Audit initialization is late and does not reconstruct agent runtime history.
- Design commit: 5216483524fcc371dfa1087675bae97c5520f66f. Design links, comparison JavaScript syntax, instruction validator and diff whitespace checks passed before that commit.

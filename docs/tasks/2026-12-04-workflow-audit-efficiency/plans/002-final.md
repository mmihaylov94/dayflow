# Final implementation contract

The scope in 001-plan.md is retained. D002's two blockers and optional comments are accepted.

- Stop-only classification requires status=stopped, scope=agent, no role identity, api_request_count=0, activations=0, reported_completed_calls=0. Other incomplete/failed rows retain normal display. Add derived observation_kind; preserve scopes, raw counts and token fields. Display separate lifecycle section and source labels.
- Audit records hash referenced prompt/result/evidence files at creation; detect modifications/missing references on rebuild. Explicit adoption preserves handwritten views first. Never accept caller recording time. Ready/merged entries are reported observations tied to SHA/PR/evidence, not automatic approvals.
- Fingerprint manifests share the original hash algorithm; comparisons enumerate changes without declaring tests reusable. Retain environment review and no blanket Markdown exemption.
- One canonical exact prompt/result pair; reuse test evidence only with reviewed delta and rationale. Coordinator may apply an already-reviewed exact prose patch after readers join; instruction changes still require relevant checks/review.
- Local-only changes; no new publication. Coordinator owns report code/docs and historical corrections; implementer owns task-record.mjs, fingerprint.mjs and validator; independent tester owns the existing two test files. All writers join before integrated verification/review.

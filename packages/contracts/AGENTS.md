# packages/contracts agent guidance

Read the root [AGENTS.md](../../AGENTS.md) for product-wide rules, and [README.md](README.md) here for the workflow.

- `openapi/openapi.yaml` is the single source of the API contract (P-56). Change it first; never define request or response shapes elsewhere.
- Every Example Object on a media type, Parameter Object or Header Object (in paths, webhooks, callbacks or components) must reference a JSON file under `examples/` through `externalValue`; `pnpm run examples` validates each referenced file against the schema next to it and fails on any file under `examples/` that nothing references. Inline `value` and `example` fields are rejected there. Examples inside schemas (`examples`/`example` keywords) are not validated. Delete an example file when nothing references it.
- The backend implements health, problem and request-ID shapes (V3-03) and account operations (V3-04 and V3-05). Preserve HTTP 200 sessions and HTTP 202 cancellation credentials. Google 202 also accepts a disjoint `mailbox_verification_required` response. Test both branches and reject mixed payloads. Keep authentication generation and contract coverage on both route prefixes. Backend builds generate types and validation schemas from this document. Keep operation IDs stable and use synthetic credentials only in examples. A change here lands together with the backend change; the backend contract tests fail when they diverge. Never name an application path in this package.
- Keep [planner fixtures](conformance/README.md) language independent. `catalog.json` supplies merge units, vocabulary, limits and defaults to the TypeScript generator. Run the backend unit and integration suites when changing these files. Keep them separate from HTTP examples.
- Do not import any application, add generated clients or create `packages/api-client`.
- A new lint exception goes in `.redocly.lint-ignore.yaml` for the single location, with a comment saying why; do not turn a rule off in `redocly.yaml` without a reason in a comment.
- Pin dependencies to exact versions. Do not set `minimumReleaseAge` to 0; an exception names one exact version with its reason.
- Verify with `pnpm run check` here (Kordrun `contracts-lint`, after `pnpm-install`). The Kordrun `contracts` rule also runs `android-host-tests`.

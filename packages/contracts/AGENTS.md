# packages/contracts agent guidance

Read the root [AGENTS.md](../../AGENTS.md) for product-wide rules, and [README.md](README.md) here for the workflow.

- `openapi/openapi.yaml` is the single source of the API contract (P-56). Change it first; never define request or response shapes elsewhere.
- Every Example Object on a media type, Parameter Object or Header Object (in paths, webhooks, callbacks or components) must reference a JSON file under `examples/` through `externalValue`; `pnpm run examples` validates each referenced file against the schema next to it and fails on any file under `examples/` that nothing references. Inline `value` and `example` fields are rejected there. Examples inside schemas (`examples`/`example` keywords) are not validated. Delete an example file when nothing references it.
- The health, problem and request-ID shapes are implemented by the backend (V3-03, P-60 and P-61 approved). A change here lands together with the backend change; the backend contract tests fail when they diverge. Never name an application path in this package.
- Do not import any application, add generated clients or create `packages/api-client`.
- A new lint exception goes in `.redocly.lint-ignore.yaml` for the single location, with a comment saying why; do not turn a rule off in `redocly.yaml` without a reason in a comment.
- Pin dependencies to exact versions. Do not set `minimumReleaseAge` to 0; an exception names one exact version with its reason.
- Verify with `pnpm run check` here (Kordrun `contracts-lint`, after `pnpm-install`). The Kordrun `contracts` rule also runs `android-host-tests`.

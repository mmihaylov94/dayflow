# @dayflow/contracts

The Dayflow HTTP API contract: one OpenAPI 3.1 document, its JSON examples and the tooling that lints and validates them. The package is private to the pnpm workspace and is never published ([MONOREPO section 6](../../docs/MONOREPO.md#6-versioning-and-releases)).

Delivered by V3-02 as a **skeleton**: the health endpoints (`GET /health/live`, `GET /health/ready`) and the shared RFC 9457 problem details response. Their shapes follow [ARCHITECTURE](../../docs/ARCHITECTURE.md#validation-and-errors) under P-60 and P-61, which are still pending owner review, so V3-03 may revise them. The server URL is relative because no deployment domain is chosen yet (P-63), and the example problems use `about:blank` as their `type` for the same reason.

## Ownership

- This package owns the API contract (P-56, [MONOREPO section 5](../../docs/MONOREPO.md#5-api-contract)). `openapi/openapi.yaml` is the **single source**: nothing else defines request or response shapes.
- A contract change lands together with its backend implementation and updated examples. Because `packages/contracts/` is in both CI path maps, a change here runs Backend checks (lint, example validation, tests, typecheck) and the Android build with its host tests (AC-MR7).
- The package imports no application. The workspace boundary check (`pnpm run boundaries:check` at the repository root) enforces this.

## Contract-first workflow

1. Change `openapi/openapi.yaml` first. It may later be split into several files; Redocly bundles them.
2. Add or update an example for every response or request shape you touch: a JSON file under `examples/`, referenced from the media type's `examples` map by an Example Object with `externalValue`, relative to the file that holds it (for `openapi/openapi.yaml`: `../examples/<area>/<name>.json`).
3. Run `pnpm run check` here and fix every problem.
4. Implement the change in its consumers:
   - **Backend (from V3-03).** TypeScript types are generated from this document, and request and response validation uses the same document; contract tests fail when the backend diverges (AC-MR5). Nothing is generated yet.
   - **Android.** Kotlin DTOs are written by hand with kotlinx-serialization and checked against the JSON examples in `examples/`, read from disk as test resources. Android never builds with Node or pnpm (AC-MR1).
   - There is no generated client and no `packages/api-client` in v3 ([MONOREPO section 2](../../docs/MONOREPO.md#2-layout)).

## Example rules

`scripts/validate-examples.ts` enforces them:

- Every Example Object of a media type, a Parameter Object or a Header Object (in paths, webhooks, callbacks or components) uses `externalValue`: a relative `.json` path with no `\`, `?` or `#`, that resolves inside `examples/` and exists. URLs, absolute paths, inline `value` and the `example` field on those objects fail. Examples inside schemas (the `examples` and `example` keywords) are not validated by this script.
- Every file under `examples/` is referenced at least once; an unreferenced file fails.
- Every referenced file is parsed as JSON and validated against the schema next to it (the media type's, parameter's or header's `schema`) with Ajv's JSON Schema 2020-12 validator in strict mode, with `ajv-formats`. Only the OpenAPI keywords `discriminator`, `xml`, `externalDocs` and `example` are added; any other unknown schema keyword (including `x-` extensions inside schemas) fails. Schemas may reference only `#/components/schemas/<name>`.
- Zero checked examples fails, so an empty or broken walk cannot pass.
- The key `x-dayflow-external-value-record` is reserved for the validator; a source Example Object that carries it fails.

How it works: the document is bundled in memory with `@redocly/openapi-core` (nothing is written). Redocly's bundler inlines each `externalValue` file as `value`, so a small preprocessor records every `externalValue` and its source file first; an Example Object without that record is an inline `value` and is rejected.

## Commands

Run `pnpm install --frozen-lockfile` at the repository root first (Kordrun `pnpm-install`).

| Command (in `packages/contracts`) | What it does |
| --- | --- |
| `pnpm run check` | Everything below, in order, after a preflight that stops with `run pnpm-install first (pnpm install --frozen-lockfile)` when dependencies are missing. Kordrun `contracts-lint`; CI "Contract checks". |
| `pnpm run typecheck` | `tsc` (TypeScript 7) over `scripts/` and `test/`, no output files. |
| `pnpm run lint` | Redocly CLI `lint` with `redocly.yaml` (`recommended-strict`). |
| `pnpm run examples` | `node scripts/validate-examples.ts`: validates the examples and prints how many were checked. |
| `pnpm run test` | `node --test test/validate-examples.test.ts`: the validator's tests, including the negative fixtures in `test/fixtures/`. |

From the repository root: `pnpm --dir packages/contracts run check`.

## Lint configuration

- `redocly.yaml` extends `recommended-strict`. `info-license` and `info-license-strict` are off because the repository is private and has no license.
- `.redocly.lint-ignore.yaml` lists single locations that a rule may skip, each with its reason. Today: `operation-4xx-response` for the two health probes, which take no input and need no authentication. The rule stays on for every other operation.
- Telemetry is off through `telemetry: off` in `redocly.yaml`; `redocly.env` (loaded by the lint script with `node --env-file`) also sets `REDOCLY_TELEMETRY=off` and turns off the update notification.

## Pinned versions

Exact versions are in `package.json` and `pnpm-lock.yaml`: `@redocly/cli` and `@redocly/openapi-core` 2.94.0, `ajv` 8.20.0, `ajv-formats` 3.0.1, `typescript` 7.0.2 and `@types/node` 26.6.12. Every version is at least one day old, as the strict `minimumReleaseAge` in `pnpm-workspace.yaml` requires; there are no exceptions.

## Not here yet

- Backend type generation, request and response validation and contract tests (V3-03).
- Sync conformance scenarios and the invariant catalog fixtures in `conformance/` (V3-07 and later).
- Any endpoint other than health.
- Problem extension members. The `Problem` schema is closed (`additionalProperties: false`) for the skeleton; V3-03 revisits RFC 9457 extension members (section 3.2) and the `/v1` additive-change rule under P-60.

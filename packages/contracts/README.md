# @dayflow/contracts

The Dayflow HTTP API contract: one OpenAPI 3.1 document, its JSON examples and the tooling that lints and validates them. The package is private to the pnpm workspace and is never published ([MONOREPO section 6](../../docs/MONOREPO.md#6-versioning-and-releases)).

It holds the [account operations](../../docs/AUTHENTICATION.md#13-endpoints) under `/v1/auth/*`, `/v1/account` and `/v1/account/*`, the health endpoints (`GET /health/live`, `GET /health/ready`, implemented by the backend since V3-03), the shared RFC 9457 problem details response and the `X-Request-Id` response header. Their shapes follow [ARCHITECTURE](../../docs/ARCHITECTURE.md#validation-and-errors) under P-60 and P-61, approved by the owner. The server URL is relative because no deployment domain is chosen yet (P-63), and problems use `about:blank` as their `type` for the same reason. The request ID is server behavior, not a validated input: the server keeps a well-formed incoming `X-Request-Id` and otherwise generates one.

The [planner conformance fixtures](conformance/README.md) added in V3-06 describe domain outcomes and fractional ordering independently of any HTTP route. The backend runs all of them except `conformance/identifiers.json`, the client-only vectors for the IDs of generated occurrences (V3-12). The Android host tests run `conformance/ordering.json` since V3-11 and, since V3-12, `conformance/identifiers.json` and the column lists of `conformance/catalog.json`; Kotlin consumption of the other files is planned.

## Ownership

- This package owns the API contract (P-56, [MONOREPO section 5](../../docs/MONOREPO.md#5-api-contract)). `openapi/openapi.yaml` is the **single source**: nothing else defines request or response shapes.
- A contract change lands together with its backend implementation and updated examples. Because `packages/contracts/` is in both CI path maps, a change here runs Backend checks (lint, example validation, tests, typecheck) and the Android build with its host tests (AC-MR7).
- The package imports no application. The workspace boundary check (`pnpm run boundaries:check` at the repository root) enforces this.

## Contract-first workflow

1. Change `openapi/openapi.yaml` first. It may later be split into several files; Redocly bundles them.
2. Add or update an example for every response or request shape you touch: a JSON file under `examples/`, referenced from the media type's `examples` map by an Example Object with `externalValue`, relative to the file that holds it (for `openapi/openapi.yaml`: `../examples/<area>/<name>.json`).
3. Run `pnpm run check` here and fix every problem.
4. Implement the change in its consumers:
   - **Backend.** Contract tests in the backend load this package (`workspace:*`) and fail when the backend diverges in either direction (AC-MR5): every documented operation must answer with documented statuses, media types, bodies and headers, and every backend route must be documented. The backend generates TypeScript types and bundles the JSON Schemas for auth requests and successful JSON responses from this document before compilation. Its controllers use those schemas with Ajv. Use synthetic examples only. Never copy real email addresses, passwords, codes or session credentials.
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

## Migration upload (V3-09)

The `migration` operations open a resumable upload session (`initial`, `merge` or `replace`; `restoreId` only and always for `replace`), store opaque chunk bytes (`application/octet-stream`, re-sendable per index), commit (stored bytes on every replay) and abort (`aborted` or `already_committed` with the stored result). The chunk bytes form one `MigrationUploadDocument` with the eight synced sections only. Merge entries are `MigrationConflict` objects wrapping the unchanged push `SyncOpResult`. New problem codes: `aborted` and `account_not_empty` (409). Cases live in `conformance/migration-upload.json`.

## Pinned versions

Exact versions are in `package.json` and `pnpm-lock.yaml`: `@redocly/cli` and `@redocly/openapi-core` 2.94.0, `ajv` 8.20.0, `ajv-formats` 3.0.1, `typescript` 7.0.2 and `@types/node` 26.6.12. Every version is at least one day old, as the strict `minimumReleaseAge` in `pnpm-workspace.yaml` requires; there are no exceptions.

## Not here yet

- Sync conformance scenarios and the invariant catalog fixtures in `conformance/` (V3-07 and later).
- Problem extension members beyond `code`, `requestId` and `errors`. The `Problem` schema stays closed (`additionalProperties: false`), and clients ignore members they do not know, so a new member is an additive change under the `/v1` rule (P-59, P-60).

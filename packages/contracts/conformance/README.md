# Planner conformance

These JSON files are portable test inputs for AC-BE9, AC-BE10 and AC-SY15–17. They describe one account and one already-merged operation or atomic group. They do not specify HTTP payloads. The backend runs all of them except `identifiers.json`, which only clients need. The Android host tests run `ordering.json` since V3-11 and, since V3-12, compare the change-capture columns with `catalog.json` and run `identifiers.json`; since V3-15 they also run the others except `migration-upload.json` (V3-17; see below).

- `catalog.json` lists all 23 identifiers, stable values, bounds, patterns and fields. Each independent field is a single-column unit. Supply every member of an updated multi-column unit. Omitted create values take the listed defaults. Row IDs and trusted server metadata are separate. Since V2.1 (D-188, D-189) the category vocabulary has 96 icon keys and 32 color keys; the original entries keep their positions and the new ones follow in picker order. `magenta` and `ultraviolet` (colors) and `sparkles` (icon) are the unknown-key examples that the references use; the keys `red`, `gold` and `star` are valid. Since protocol 2 a category color is a named key or matches `patterns.color` (`#RRGGBB`, upper case).
- Since protocol 2 (D-218) goals have the kind `outcome`, the values of `vocabulary.goal_status`, the unit `dates`, and `status`, `description` and `plan` as independent fields; `limits.goal_text` bounds the two texts. `baseline.json` still holds its goal as protocol 1 writes it: take the catalog defaults for every column that a stored row or a create does not list.
- Start each case from a fresh copy of `baseline.json`. Patch the listed `before` rows by entity and ID, inserting missing rows. An explicit tombstone array replaces history. Dates, local times, wall datetimes and UTC instants are ISO strings. Goal amounts are integer hundredths.
- Evaluate the complete `group`. A conversion includes `sourceTaskId`, the original parent ID. If the subtask moved or disappeared, save the new task and leave the source alone (AC-TA27). Check the expected code and rule on rejection, preserving both original state and intent. For success, compare each listed subset of fields by ID, absences, tombstones, adjustment and progress where given. No array order is implied for entities.
- `ordering.json` specifies ordered IDs, insertion results, initial keys, repeated insertions and invalid bounds. Use ordinal ASCII comparison of key then ID. A terminal zero would make a strict midpoint impossible for some prefixes.
- Its `initial` section (V3-11) lists the ascending keys that `count` rows get when none has a key yet, such as the rows of one parent in the Room 14 to 15 migration. Assign them by bisection: the row at index `floor(count / 2)` gets the key between the two open bounds, then each half is filled the same way, with that key as its new bound. Every key comes from the same insertion function as `insertions`.
- `identifiers.json` (V3-12, P-77) fixes the IDs of generated occurrences and their copied checklist items, so every device derives the same ones. They are name-based UUIDs, version 5 (RFC 9562): the SHA-1 digest of the 16 bytes of `namespace` followed by the UTF-8 name, cut to 16 bytes, with the version and variant bits set, in lower case. `names` holds the two name formats: IDs are inserted exactly as stored and the date is ISO-8601. `published` is a reference vector from outside Dayflow with the DNS namespace; `occurrences` and `occurrenceItems` list the inputs, the name and the expected ID. The namespace, the formats and the vectors never change, because synchronized rows depend on them. Every other ID is random.

Android host tests run the rule, merge, push and pull fixtures in Kotlin as well as the ordering and identifier vectors; cases the device cannot produce are listed with a reason in the tests.

| Cases | Primary coverage |
| --- | --- |
| [Tasks](tasks.json) | T1–T7, schedule, content, legacy writes, account isolation |
| [Series](series.json) | S1–S5, generation progress, calendar grid and chain cuts |
| [Groups](groups.json) | C1–C3, child links, completion, conversion, scheduling and deletion |
| [References](references.json) | C4–C6, G1–G5, replacement, goal unlinking, progress and create precedence |
| [Ordering](ordering.json) | P-78, concurrent ties and PostgreSQL comparison |
| [Identifiers](identifiers.json) | P-77, deterministic IDs of generated occurrences and their items (client only) |

From the repository root in Windows Command Prompt, run the following checks. The external integration command requires the isolated test database described in the [setup guide](../../../README.md#local-development-database-external-postgresql-18).

```bat
pnpm install --frozen-lockfile
pnpm --dir packages\contracts run check
pnpm --filter @dayflow/backend run test
pnpm --filter @dayflow/backend run test:integration:external
```

## Sync conformance (V3-07)

`sync-merge.json` and `sync-push.json` are portable inputs for AC-SY3, AC-SY7–10, AC-SY14, AC-SY18, AC-SY25, AC-SY28, AC-SY29, AC-SY31–34 and the merge scenarios of `docs/SYNC_PROTOCOL.md` §6 and §10. Entity names on the wire are singular (`task`, `task_series`, `task_checklist_item`, `series_checklist_item`, `list`, `list_item`, `category`, `goal`). The `before` and `after` sections use the planner table names of the files above (`tasks`, `task_checklist_items`, ...).

**`sync-merge.json`** is an array of pure merge cases. `fn` names the function: `mergeUnit` (`entity`, `unit`, `stored`, `from`, `to`, `expect: {outcome, value}`, where `value` is the whole unit after the merge, and the server's unit when the outcome is `noop` or `conflict`), `mergeDependent` (`scheduleOutcome`, `stored`, `from`, `to`, `expect`: `applied`, `noop`, `conflict` or `skipped`), `createAsUpdate` (`entity`, `base`, `values`, `expect`: the differing units as `{from, to}`, create-only columns ignored) and `sameCaptured` (`entity`, `stored`, `base`, `expect`: boolean). Units are the ones of `catalog.json`; an independent column is a one-column unit named by the column. No case reads a clock: a vector that differs only in instants of a set timestamp gives the same outcome.

**`sync-push.json`** is an array of `{name, area, before?, steps, after?}` cases for `POST /v1/sync/push`. Each case starts from a fresh account holding `baseline.json` patched by `before` (same patch rules as above), all rows at one seed revision. A step is `{device, headers?, body, expect}`; the runner supplies `deviceId` (one installation and session per `device` label), a unique `batchId` and the `Idempotency-Key` header, the current `cursor` and the default protocol and data-generation headers. A string `"+n"` anywhere in a request or expectation is the seed revision plus `n`. A step `{device, replay: i, expect}` re-sends step `i` unchanged. `expect` holds `http`, `revision` (the response's top-level revision), `results` (matched by position, each expected object a subset of the actual one), `problem` (a subset of the problem body), and `identical` (a replay returns the original bytes). Inside an expected object, `$absent` lists keys that must be missing, and an expected `{ "$contains": [...] }` requires every listed object to be a subset of some element of the actual array. `after` lists `rows` (subsets by ID), `absent` IDs and exact `tombstones` (subsets by entity and ID) once all steps have run. A case may carry a `config` object of test-only server settings (for example `{"syncMaxGroupChanges": 2}`, which `group-too-large` needs to reach the per-group member limit); the integration runner serves such a case from an app started with those settings, and every case runs. The settings are never read from the environment. The cases of area `protocol` set `Dayflow-Sync-Protocol` per step: an account raised to protocol 2 answers a step with protocol 1, a replay included, with 426. An adjustment expectation names the changed `field` and its final `value`.

## Sync pull, snapshot and retention (V3-08)

`sync-pull.json` is an array of `{name, area, config?, remove?, before?, steps}` cases for `GET /v1/sync/changes`, `GET /v1/sync/snapshot` and the retention job (`area`: `pull`, `snapshot` or `retention`). It reuses the `sync-push.json` conventions: each case starts from a fresh account holding `baseline.json` patched by `before`, all rows at the seed revision; a string `"+n"` anywhere is the seed revision plus `n`; `device` labels name one installation and session each; expectations are subsets (`$absent` and `$contains` as above). `remove` deletes baseline rows before the first step: `"all"` for an empty account, or an object of table name to row IDs, listed in an order that respects references. `config` is as for `sync-push.json`.

Every device keeps a local state: a cursor, an open run and the item of highest revision per key (a live row wins a tie). A step has exactly one of:

- **push** `{device, body, expect}` or `{device, replay: i, expect}`: as `sync-push.json`; the runner supplies `cursor` (the server's last revision) when `body` has none.
- **pull** `{device, pull: {cursor?, upTo?, limit?}, headers?, expect}`: with no `cursor` the step continues the device's open run (its `nextCursor` and fixed `upTo`) or starts one from the device cursor; an explicit `cursor` starts a new run (with `upTo` only when given). A response with `hasMore: false` ends the run and moves the device cursor to `nextCursor`. `headers` override or remove (`null`) the default protocol and generation headers. `expect`: `http`, then a subset of the body (`upTo`, `nextCursor`, `hasMore`, `lastRevision`, `changes`, ...), `absent` (body keys that must be missing, for example `lastRevision` on a non-final page) or `problem`. `changes` is the exact ordered list of `{entity, id, revision, deleted?, reason?, values?}` subsets: by revision, then entity (category, goal, list, task_series, series_checklist_item, task, task_checklist_item, list_item), then ID in byte order. A page never splits a revision, so a revision larger than `limit` comes whole.
- **snapshot** `{device, snapshot: {after?, limit?}, headers?, expect}`: `after` is `"next"` (the device's last `next`) or a `<entity>:<id>` key. The generation header is omitted on the first page and sent as `1` otherwise, unless `headers` say otherwise. `expect` adds `rows`, the ordered `entity:id` keys of the live rows, and `tombstones`, an exact ordered list of subsets (`deleted`, `reason`, `replacedBy`).
- **converged** `{device, converged: true}`: the device's folded state equals the server's live rows and tombstones.
- **clock** `{clock: "+181d"}`: sets the server clock to that many days after the start of the case. The case's pushes, tombstones and retention run use it; the cutoff is `now` minus `SYNC_RETENTION_DAYS` and an item strictly older is expired.
- **retention** `{retention: true, expect: {prunedThrough, tombstones, processedOps?}}`: runs the job once with the current clock; `tombstones` and `processedOps` are the numbers removed from the account under test, `prunedThrough` the account's value afterwards.
- **setGeneration** `{setGeneration: n}`: sets the account's data generation (after a push has created its sync state).

Obligations the cases pin for a client:
- The first snapshot page omits `Dayflow-Data-Generation` or sends the `dataGeneration` of the 409 it received; a continuation page (`after`) always sends it.
- A pull run ends when a final page's `lastRevision` equals its `upTo`; if it is higher, start the next run at once. A child may arrive in a run before its newly created parent (the parent changed again above `upTo`); keep the child until the next run brings the parent.
- Snapshot, then a pull from `startRevision`, folded by highest revision, equals the server state: nothing missing, nothing resurrected.
- A cursor below `pruned_through`, ahead of `last_revision`, or a stale generation is `409 resetRequired`; a batch replayed after its record was removed is also 409 and is never re-executed.

A case may list `holding`: the devices that start out holding the seed state (every row and tombstone at the seed revision); other devices start empty. `converged` compares a device's whole state with the server, so a device that pulls only from the seed revision must hold the seed.

## Migration upload (`migration-upload.json`, V3-09)

Cases for `POST /v1/migration/uploads` and its chunk, commit and abort operations. `account` is `empty` (no planner rows) or `seeded` (the baseline at the seed revision). A `document` is `"baseline"` (the baseline rows as the eight synced sections, wire columns only) or `{baseline: true, extraSections}`; the runner encodes `{format: "app.dayflow.upload", version: 1, sections}` as UTF-8 JSON and splits it into `parts` byte slices.

- **open** `{open: {mode, restoreId?, parts}, document, expect}`: opens a session for the document's size, slice count and SHA-256. `expect.http` is 201 for a new session or 200 for a committed restore ID.
- **chunks** `{chunks: "all" | [index, ...], expect}`: sends the named slices of the case's latest upload in order (an index may repeat).
- **commit** / **abort** `{commit: true | abort: true, expect}`: `identical: true` asserts the bytes equal the earlier commit answer of the same upload.
- **clock** `{clock: "+7d+1ms"}`: advances the server clock.

`expect` holds `http`, then a body subset (`body`), or `problem` with optional exact `errors`. Obligations for a client: re-send a chunk or a commit freely; after a lost commit response, commit or abort again; after `aborted`, open a new session.

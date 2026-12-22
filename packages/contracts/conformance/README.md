# Planner conformance

These JSON files are portable test inputs for AC-BE9, AC-BE10 and AC-SY15–17. They describe one account and one already-merged operation or atomic group. They do not specify HTTP payloads. Kotlin execution is future work.

- `catalog.json` lists all 21 identifiers, stable values, bounds and fields. Each independent field is a single-column unit. Supply every member of an updated multi-column unit. Omitted create values take the listed defaults. Row IDs and trusted server metadata are separate.
- Start each case from a fresh copy of `baseline.json`. Patch the listed `before` rows by entity and ID, inserting missing rows. An explicit tombstone array replaces history. Dates, local times, wall datetimes and UTC instants are ISO strings. Goal amounts are integer hundredths.
- Evaluate the complete `group`. A conversion includes `sourceTaskId`, the original parent ID. If the subtask moved or disappeared, save the new task and leave the source alone (AC-TA27). Check the expected code and rule on rejection, preserving both original state and intent. For success, compare each listed subset of fields by ID, absences, tombstones, adjustment and progress where given. No array order is implied for entities.
- `ordering.json` specifies ordered IDs, insertion results, repeated insertions and invalid bounds. Use ordinal ASCII comparison of key then ID. A terminal zero would make a strict midpoint impossible for some prefixes.

| Cases | Primary coverage |
| --- | --- |
| [Tasks](tasks.json) | T1–T7, schedule, content, legacy writes, account isolation |
| [Series](series.json) | S1–S5, generation progress, calendar grid and chain cuts |
| [Groups](groups.json) | C1–C3, child links, completion, conversion, scheduling and deletion |
| [References](references.json) | C4–C6, G1–G3, replacement, goal unlinking, progress and create precedence |
| [Ordering](ordering.json) | P-78, concurrent ties and PostgreSQL comparison |

From the repository root in Windows Command Prompt, run the following checks. The external integration command requires the isolated test database described in the [setup guide](../../../README.md#local-development-database-external-postgresql-18).

```bat
pnpm install --frozen-lockfile
pnpm --dir packages\contracts run check
pnpm --filter @dayflow/backend run test
pnpm --filter @dayflow/backend run test:integration:external
```

## Sync conformance (V3-07)

`sync-merge.json` and `sync-push.json` are portable inputs for AC-SY3, AC-SY7–10, AC-SY14, AC-SY18, AC-SY25, AC-SY28, AC-SY29, AC-SY31–34 and the merge scenarios of `docs/SYNC_PROTOCOL.md` §6 and §10. Entity names on the wire are singular (`task`, `task_series`, `task_checklist_item`, `series_checklist_item`, `list`, `list_item`, `category`, `goal`). The `before` and `after` sections use the planner table names of the files above (`tasks`, `task_checklist_items`, ...). Kotlin execution is future work.

**`sync-merge.json`** is an array of pure merge cases. `fn` names the function: `mergeUnit` (`entity`, `unit`, `stored`, `from`, `to`, `expect: {outcome, value}`, where `value` is the whole unit after the merge, and the server's unit when the outcome is `noop` or `conflict`), `mergeDependent` (`scheduleOutcome`, `stored`, `from`, `to`, `expect`: `applied`, `noop`, `conflict` or `skipped`), `createAsUpdate` (`entity`, `base`, `values`, `expect`: the differing units as `{from, to}`, create-only columns ignored) and `sameCaptured` (`entity`, `stored`, `base`, `expect`: boolean). Units are the ones of `catalog.json`; an independent column is a one-column unit named by the column. No case reads a clock: a vector that differs only in instants of a set timestamp gives the same outcome.

**`sync-push.json`** is an array of `{name, area, before?, steps, after?}` cases for `POST /v1/sync/push`. Each case starts from a fresh account holding `baseline.json` patched by `before` (same patch rules as above), all rows at one seed revision. A step is `{device, headers?, body, expect}`; the runner supplies `deviceId` (one installation and session per `device` label), a unique `batchId` and the `Idempotency-Key` header, the current `cursor` and the default protocol and data-generation headers. A string `"+n"` anywhere in a request or expectation is the seed revision plus `n`. A step `{device, replay: i, expect}` re-sends step `i` unchanged. `expect` holds `http`, `revision` (the response's top-level revision), `results` (matched by position, each expected object a subset of the actual one), `problem` (a subset of the problem body), and `identical` (a replay returns the original bytes). Inside an expected object, `$absent` lists keys that must be missing, and an expected `{ "$contains": [...] }` requires every listed object to be a subset of some element of the actual array. `after` lists `rows` (subsets by ID), `absent` IDs and exact `tombstones` (subsets by entity and ID) once all steps have run. A case may carry a `config` object of test-only server settings (for example `{"syncMaxGroupChanges": 2}`, which `group-too-large` needs to reach the per-group member limit); the integration runner serves such a case from an app started with those settings, and every case runs. The settings are never read from the environment. An adjustment expectation names the changed `field` and its final `value`.

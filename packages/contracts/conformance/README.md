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

# v1 data model

Status: proposed local model supporting the agreed v1 requirements. This is not a committed database migration or future API contract.

## Task

| Field | Type | Rule |
| --- | --- | --- |
| id | UUID | Generated once on creation; immutable |
| title | String | Required; trimmed; maximum 200 Unicode code points (D-11) |
| categoryId | Stable string ID | Exactly one supported category |
| notes | Nullable string | Plain text; maximum 10,000 Unicode code points (D-11); blank stored as null |
| weekStart | Local calendar date | Monday of assigned week under the proposed week convention; required in v1 |
| createdAt | UTC instant | Recorded once on creation |
| updatedAt | UTC instant | Updated on every persisted user change |
| completedAt | Nullable UTC instant | Null means incomplete; otherwise records completion |

Use `completedAt` as the completion source of truth rather than a second mutable boolean. Reopening clears the timestamp. Completing again records a new timestamp. A dedicated completion event log is not part of v1.

## Category catalog

| Stable ID | Display name |
| --- | --- |
| work_tasks | Work Tasks |
| personal_development | Personal Development |
| events | Events |
| shopping | Shopping |
| random | Random |
| fitness | Fitness |

The catalog is implemented as `app.dayflow.task.Category` in shared code, with `id` as the persisted key.

The catalog is hardcoded in v1. Persist IDs rather than display names or enum ordinal positions. This allows future category management to preserve existing task associations. A category-management table and UI are deferred to v3.

## Storage and behavior

- Read tasks by `weekStart`; group by the catalog order.
- Proposed ordering: incomplete before complete, then ascending `createdAt`, then ID.
- Index the assigned week if appropriate for the chosen storage implementation.
- Updating category or week changes the existing row atomically.
- Proposed v1 deletion is physical deletion after confirmation. Synchronizable deletion markers belong to the v4 migration and sync design.
- Validate title, category, notes and normalized week in shared application logic, not only in UI controls.
- Timestamps are UTC instants; assigned weeks are local calendar dates. Changing device timezone must not move existing tasks to another week.
- Inject the clock for deterministic boundary tests. Do not assume device timestamps provide reliable cross-device conflict ordering.

## Future migrations

v2 introduces unassigned tasks, so `weekStart` may become nullable; it also needs a defined relationship between optional planned days and weeks. v3 introduces managed category records. v4 adds account ownership and the metadata required by the chosen sync protocol. Specify and test each migration when that release is built.

No recurrence, priority, project, day, reminder, account, agent assignment or remote version fields are required for v1.

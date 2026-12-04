# v1 data model

Status: implemented local schema v1 (Room), updated 2026-12-03. It lives in `apps/mobile/composeApp/src/commonMain/kotlin/app/dayflow/data/`. It is the on-device storage format, not a future API contract.

## Task

Domain model: `app.dayflow.task.Task`. Storage entity: `app.dayflow.data.TaskEntity`, table `tasks`. Mapping functions convert between them; there are no Room TypeConverters.

| Field | Column | SQL type | Encoding and rule |
| --- | --- | --- | --- |
| id | `id` | TEXT NOT NULL, primary key | Canonical lowercase UUID (`TaskId`). Generated once on creation; immutable |
| title | `title` | TEXT NOT NULL | Required; trimmed; maximum 200 Unicode code points (D-11) |
| categoryId | `category_id` | TEXT NOT NULL | Catalog `Category.id`, never the display name or enum ordinal |
| notes | `notes` | TEXT NULL | Plain text, multiline allowed; maximum 10,000 Unicode code points (D-11); blank stored as NULL |
| weekStart | `week_start` | TEXT NOT NULL | ISO-8601 date (`yyyy-MM-dd`) of the Monday of the assigned week (D-13, D-14) |
| createdAt | `created_at` | INTEGER NOT NULL | Epoch milliseconds UTC. Recorded once on creation |
| updatedAt | `updated_at` | INTEGER NOT NULL | Epoch milliseconds UTC. Changes only when a real change is saved |
| completedAt | `completed_at` | INTEGER NULL | Epoch milliseconds UTC; NULL means incomplete |

Index: `index_tasks_week_start` on `week_start`.

`completedAt` is the completion source of truth; there is no completion boolean column (`Task.isCompleted` is derived). Reopening clears the timestamp. Completing again records a new timestamp. A dedicated completion event log is not part of v1.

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

The catalog is hardcoded in v1. Persist IDs rather than display names or enum ordinal positions. This allows future category management to preserve existing task associations. A category-management table and UI are deferred to v3. A stored category ID outside the catalog can only come from an out-of-band database edit; reading such a row fails loudly rather than silently re-categorizing it.

## Storage and behavior

- **Week reads.** Tasks are read by `week_start`. The week is a calendar date, so no instant-to-date conversion happens in the storage path, and changing the device timezone or clock never moves a task (D-14).
- **Ordering (confirmed, D-15).** Catalog category order, then incomplete before complete, then ascending `createdAt`, then ID. It is applied in shared Kotlin (`TaskDisplayOrder`), not in SQL, because the catalog order is not stored.
- **Focused, atomic updates.** Each repository operation is one SQL statement: an edit updates title, category, notes and week together (D-20); move, complete and reopen write only their own columns. `id` and `created_at` are never updated. Updates and their read-back run in one immediate write transaction.
- **No-op semantics (D-17).** An edit that matches the stored values, a move to the same week, completing a completed task and reopening an incomplete task write nothing and leave `updatedAt` unchanged.
- **Deletion (D-16).** Deletion physically removes the row. The UI asks for confirmation first (D-30). Synchronizable deletion markers belong to the v4 migration and sync design.
- **Validation.** Title, category and notes are validated in shared code (`validateTaskInput`) before any storage access; invalid input is never written. The week is type-safe: `WeekStart` can only hold a Monday (D-19).
- **Instants.** UTC instants are stored at millisecond precision and truncated before they are returned, so a returned task equals the same task read later.
- **Clock.** The clock is injected for deterministic tests. Device timestamps do not provide reliable cross-device conflict ordering.

## Migration policy

- The current schema is version 1. Its exported JSON is committed at `apps/mobile/composeApp/schemas/app.dayflow.data.DayflowDatabase/1.json`; the build regenerates it, so schema drift shows up in review.
- Every schema change bumps the database version and adds a Room `Migration` with a migration test.
- Destructive fallback is never enabled. A database at an unknown version fails to open instead of being wiped.

## Future migrations

v2 introduces unassigned tasks, so `weekStart` may become nullable; it also needs a defined relationship between optional planned days and weeks. v3 introduces managed category records. v4 adds account ownership and the metadata required by the chosen sync protocol. Specify and test each migration when that release is built.

No recurrence, priority, project, day, reminder, account, agent assignment or remote version fields are required for v1.

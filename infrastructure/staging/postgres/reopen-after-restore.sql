-- Reopens synchronization after the live database was restored to an earlier moment
-- (RECOVERY.md). Devices may hold cursors the restored server never handed out, or will hand out
-- again for other rows. Every account therefore gets a new data generation and a revision above
-- every earlier one, so each device is told to resynchronize (409 resetRequired) before anything
-- else, also after new writes and after a second restore: both values come from the clock.
--
-- Run it through bin/promote-restore.sh. It refuses without the name of the restore in the setting
-- dayflow.reopen_restore. Plain SQL without psql commands, unqualified names, one transaction.
BEGIN;
SET LOCAL lock_timeout = '10s';

DO $$
BEGIN
  IF COALESCE(current_setting('dayflow.reopen_restore', true), '') !~ '^[a-z0-9][a-z0-9-]{2,40}$' THEN
    RAISE EXCEPTION 'reopen-after-restore: set dayflow.reopen_restore to the name of the restore';
  END IF;
END
$$;

LOCK TABLE account_sync, sync_processed_ops, sessions IN SHARE ROW EXCLUSIVE MODE;

-- An account whose first synchronization came after the restore point has no row yet. The same
-- expression as lockAccount in apps/backend/src/database/account-lock.ts.
INSERT INTO account_sync (account_id, last_revision)
SELECT a.id, GREATEST(0,
    (SELECT max(revision) FROM categories WHERE account_id = a.id),
    (SELECT max(revision) FROM goals WHERE account_id = a.id),
    (SELECT max(revision) FROM task_series WHERE account_id = a.id),
    (SELECT max(revision) FROM tasks WHERE account_id = a.id),
    (SELECT max(revision) FROM task_checklist_items WHERE account_id = a.id),
    (SELECT max(revision) FROM series_checklist_items WHERE account_id = a.id),
    (SELECT max(revision) FROM lists WHERE account_id = a.id),
    (SELECT max(revision) FROM list_items WHERE account_id = a.id),
    (SELECT max(revision) FROM tombstones WHERE account_id = a.id))
FROM accounts a
ON CONFLICT (account_id) DO NOTHING;

-- Milliseconds for the revision (13 digits; the protocol allows 16). Minutes for the generation,
-- because its header allows at most 9 digits and seconds need 10.
UPDATE account_sync s
SET last_revision = v.revision, pruned_through = v.revision, data_generation = v.generation, updated_at = now()
FROM (
  SELECT account_id,
    GREATEST(last_revision + 1000000, floor(extract(epoch FROM now()) * 1000)::bigint) AS revision,
    GREATEST(data_generation + 1, floor(extract(epoch FROM now()) / 60)::integer) AS generation
  FROM account_sync
) v
WHERE v.account_id = s.account_id;

DELETE FROM sync_processed_ops o USING account_sync s
WHERE s.account_id = o.account_id AND o.data_generation < s.data_generation;

-- A session revoked after the restore point would work again. Every device signs in once more.
DELETE FROM sessions;
COMMIT;

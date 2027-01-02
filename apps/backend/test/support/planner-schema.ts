// Prisma does not model column collation or CHECKs. Specify just these properties
// independently on the *fresh* side. Never copy migration SQL, modify the migrated
// schema, or exclude differences from the catalog or pg_dump comparison.
import type { OpenSession } from './database-session.js';
import { schemaIdentifier } from './database-target.js';

const ORDERED = ['categories', 'task_checklist_items', 'series_checklist_items', 'list_items'];

// For the database-level comparison only, psql also executes this in a fresh
// throwaway container database. Its search path selects public.
export const PLANNER_PROPERTIES = `
  -- ALTER TYPE is how PostgreSQL changes collation. Fail if that would
  -- accidentally repair a type mismatch on the reference side.
  DO $guard$
  BEGIN
    IF EXISTS (
      SELECT FROM information_schema.columns
      WHERE table_schema = current_schema() AND data_type <> 'text'
        AND ((table_name IN ('categories', 'task_checklist_items', 'series_checklist_items', 'list_items')
              AND column_name IN ('id', 'sort_key'))
          OR (table_name = 'categories' AND column_name = 'name_key')
          OR (table_name IN ('tasks', 'task_series') AND column_name = 'category_id'))
    ) THEN
      RAISE EXCEPTION 'planner collation requires text columns';
    END IF;
  END
  $guard$;
  ${ORDERED.map((table) => `ALTER TABLE ${table}
    ALTER COLUMN id TYPE text COLLATE "C",
    ALTER COLUMN sort_key TYPE text COLLATE "C";
  ALTER TABLE ${table} ADD CONSTRAINT ${table}_sort_check
    CHECK (sort_key ~ '^[0-9A-Za-z]*[1-9A-Za-z]$');`).join('\n')}
  ALTER TABLE categories ALTER COLUMN name_key TYPE text COLLATE "C";
  ALTER TABLE tasks ALTER COLUMN category_id TYPE text COLLATE "C";
  ALTER TABLE task_series ALTER COLUMN category_id TYPE text COLLATE "C";
  ALTER TABLE tasks ADD CONSTRAINT tasks_occurrence_check CHECK (series_id IS NULL OR occurrence_date IS NOT NULL);
  ALTER TABLE tombstones
    ADD CONSTRAINT tombstones_entity_check CHECK (entity IN (
      'categories', 'goals', 'task_series', 'tasks', 'task_checklist_items', 'series_checklist_items', 'lists', 'list_items'
    )),
    ADD CONSTRAINT tombstones_reason_check CHECK (reason IN ('deleted', 'replaced')),
    ADD CONSTRAINT tombstones_replacement_check CHECK (replaced_by IS NULL OR (entity = 'categories' AND replaced_by <> id));
  -- V3-07 sync state.
  ALTER TABLE account_sync
    ADD CONSTRAINT account_sync_last_revision_check CHECK (last_revision >= 0),
    ADD CONSTRAINT account_sync_data_generation_check CHECK (data_generation >= 1),
    ADD CONSTRAINT account_sync_pruned_through_check CHECK (pruned_through >= 0 AND pruned_through <= last_revision),
    ADD CONSTRAINT account_sync_min_protocol_check CHECK (min_protocol >= 1);
  ALTER TABLE sync_processed_ops
    ADD CONSTRAINT sync_processed_ops_request_hash_check CHECK (octet_length(request_hash) = 32),
    ADD CONSTRAINT sync_processed_ops_revision_check CHECK (revision IS NULL OR revision > 0),
    ADD CONSTRAINT sync_processed_ops_device_id_check CHECK (device_id ~ '^[A-Za-z0-9._:-]{1,64}$'),
    ADD CONSTRAINT sync_processed_ops_batch_id_check CHECK (batch_id ~ '^[A-Za-z0-9._:-]{1,64}$');
  -- V3-09 migration uploads.
  ALTER TABLE migration_uploads
    ADD CONSTRAINT migration_uploads_mode_check CHECK (mode IN ('initial', 'merge', 'replace')),
    ADD CONSTRAINT migration_uploads_state_check CHECK (state IN ('open', 'committed', 'aborted', 'superseded', 'expired')),
    ADD CONSTRAINT migration_uploads_restore_id_check CHECK ((mode = 'replace') = (restore_id IS NOT NULL) AND (restore_id IS NULL OR restore_id ~ '^[A-Za-z0-9._:-]{1,64}$')),
    ADD CONSTRAINT migration_uploads_result_check CHECK ((state = 'committed') = (result IS NOT NULL)),
    ADD CONSTRAINT migration_uploads_ended_check CHECK ((state = 'open') = (ended_at IS NULL)),
    ADD CONSTRAINT migration_uploads_sha256_check CHECK (octet_length(sha256) = 32),
    ADD CONSTRAINT migration_uploads_size_check CHECK (total_bytes > 0 AND chunk_count > 0);
  CREATE UNIQUE INDEX migration_uploads_restore_key ON migration_uploads (account_id, restore_id) WHERE state IN ('open', 'committed');
  ALTER TABLE migration_upload_chunks
    ADD CONSTRAINT migration_upload_chunks_index_check CHECK (index >= 0);
`;

/** Supplement db push inside one isolated, empty run schema. */
export async function addPlannerProperties(open: OpenSession, schema: string): Promise<void> {
  const name = schemaIdentifier(schema);
  await open.session.assertHeld();
  await open.client.query('BEGIN');
  try {
    await open.client.query(`SET LOCAL search_path = ${name}`);
    await open.client.query(PLANNER_PROPERTIES);
    await open.client.query('COMMIT');
  } catch (error) {
    await open.client.query('ROLLBACK');
    throw error;
  }
}

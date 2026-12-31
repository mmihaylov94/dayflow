BEGIN;
SET LOCAL search_path = public, pg_catalog;
REVOKE ALL ON TABLE _prisma_migrations FROM dayflow_runtime;
GRANT SELECT, INSERT, UPDATE, DELETE ON TABLE
  accounts,
  password_identities,
  pending_registrations,
  email_challenges,
  devices,
  sessions,
  auth_limits,
  google_identities,
  google_nonces,
  deleted_sessions,
  cancellations,
  categories,
  goals,
  task_series,
  tasks,
  task_checklist_items,
  series_checklist_items,
  lists,
  list_items,
  tombstones,
  account_sync,
  sync_processed_ops,
  migration_uploads,
  migration_upload_chunks
TO dayflow_runtime;
COMMIT;

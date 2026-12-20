-- V3-07 sync push. Expand only: two new tables, no change to existing ones.
-- account_sync is the per-account commit counter (P-76). Every planner writer takes its row
-- FOR UPDATE and the application inserts a missing row with the same expression as the
-- backfill below. sync_processed_ops keeps the exact response of each pushed batch for
-- the retention period (SYNC_RETENTION_DAYS).
BEGIN;

CREATE TABLE "account_sync" (
    "account_id" UUID NOT NULL,
    "last_revision" BIGINT NOT NULL DEFAULT 0,
    "data_generation" INTEGER NOT NULL DEFAULT 1,
    "pruned_through" BIGINT NOT NULL DEFAULT 0,
    "updated_at" TIMESTAMPTZ(3) NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT "account_sync_last_revision_check" CHECK ("last_revision" >= 0),
    CONSTRAINT "account_sync_data_generation_check" CHECK ("data_generation" >= 1),
    CONSTRAINT "account_sync_pruned_through_check" CHECK ("pruned_through" >= 0 AND "pruned_through" <= "last_revision"),
    CONSTRAINT "account_sync_pkey" PRIMARY KEY ("account_id")
);

CREATE TABLE "sync_processed_ops" (
    "account_id" UUID NOT NULL,
    "device_id" TEXT NOT NULL,
    "batch_id" TEXT NOT NULL,
    "request_hash" BYTEA NOT NULL,
    "revision" BIGINT,
    "data_generation" INTEGER NOT NULL,
    "response" BYTEA NOT NULL,
    "created_at" TIMESTAMPTZ(3) NOT NULL,

    CONSTRAINT "sync_processed_ops_request_hash_check" CHECK (octet_length("request_hash") = 32),
    CONSTRAINT "sync_processed_ops_revision_check" CHECK ("revision" IS NULL OR "revision" > 0),
    CONSTRAINT "sync_processed_ops_device_id_check" CHECK ("device_id" ~ '^[A-Za-z0-9._:-]{1,64}$'),
    CONSTRAINT "sync_processed_ops_batch_id_check" CHECK ("batch_id" ~ '^[A-Za-z0-9._:-]{1,64}$'),
    CONSTRAINT "sync_processed_ops_pkey" PRIMARY KEY ("account_id","device_id","batch_id")
);

CREATE INDEX "sync_processed_ops_account_id_created_at_idx" ON "sync_processed_ops"("account_id", "created_at");

ALTER TABLE "account_sync" ADD CONSTRAINT "account_sync_account_id_fkey" FOREIGN KEY ("account_id") REFERENCES "accounts"("id") ON DELETE CASCADE ON UPDATE NO ACTION;
ALTER TABLE "sync_processed_ops" ADD CONSTRAINT "sync_processed_ops_account_id_fkey" FOREIGN KEY ("account_id") REFERENCES "accounts"("id") ON DELETE CASCADE ON UPDATE NO ACTION;

-- One row per existing account. GREATEST ignores NULLs, so an account without planner rows
-- starts at 0. V3-06 has no planner writer, so no revision can move during this statement.
INSERT INTO "account_sync" ("account_id", "last_revision")
SELECT a."id", GREATEST(0,
    (SELECT max("revision") FROM "categories" WHERE "account_id" = a."id"),
    (SELECT max("revision") FROM "goals" WHERE "account_id" = a."id"),
    (SELECT max("revision") FROM "task_series" WHERE "account_id" = a."id"),
    (SELECT max("revision") FROM "tasks" WHERE "account_id" = a."id"),
    (SELECT max("revision") FROM "task_checklist_items" WHERE "account_id" = a."id"),
    (SELECT max("revision") FROM "series_checklist_items" WHERE "account_id" = a."id"),
    (SELECT max("revision") FROM "lists" WHERE "account_id" = a."id"),
    (SELECT max("revision") FROM "list_items" WHERE "account_id" = a."id"),
    (SELECT max("revision") FROM "tombstones" WHERE "account_id" = a."id"))
FROM "accounts" a;

COMMIT;

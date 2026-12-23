-- V3-09 migration upload and account replace. Expand only: two new tables, no change to
-- existing ones. migration_uploads holds one resumable upload session per row (its state machine
-- runs under the account lock) and, once committed, the exact response bytes of the commit.
-- migration_upload_chunks stages the opaque chunk bytes until commit, abort, supersession or expiry.
BEGIN;

CREATE TABLE "migration_uploads" (
    "id" UUID NOT NULL,
    "account_id" UUID NOT NULL,
    "installation_id" TEXT NOT NULL,
    "mode" TEXT NOT NULL,
    "restore_id" TEXT,
    "state" TEXT NOT NULL,
    "total_bytes" BIGINT NOT NULL,
    "chunk_count" INTEGER NOT NULL,
    "sha256" BYTEA NOT NULL,
    "created_at" TIMESTAMPTZ(3) NOT NULL,
    "expires_at" TIMESTAMPTZ(3) NOT NULL,
    "ended_at" TIMESTAMPTZ(3),
    "commit_revision" BIGINT,
    "data_generation" INTEGER,
    "result" BYTEA,

    CONSTRAINT "migration_uploads_mode_check" CHECK ("mode" IN ('initial', 'merge', 'replace')),
    CONSTRAINT "migration_uploads_state_check" CHECK ("state" IN ('open', 'committed', 'aborted', 'superseded', 'expired')),
    CONSTRAINT "migration_uploads_restore_id_check" CHECK (("mode" = 'replace') = ("restore_id" IS NOT NULL) AND ("restore_id" IS NULL OR "restore_id" ~ '^[A-Za-z0-9._:-]{1,64}$')),
    CONSTRAINT "migration_uploads_result_check" CHECK (("state" = 'committed') = ("result" IS NOT NULL)),
    CONSTRAINT "migration_uploads_ended_check" CHECK (("state" = 'open') = ("ended_at" IS NULL)),
    CONSTRAINT "migration_uploads_sha256_check" CHECK (octet_length("sha256") = 32),
    CONSTRAINT "migration_uploads_size_check" CHECK ("total_bytes" > 0 AND "chunk_count" > 0),
    CONSTRAINT "migration_uploads_pkey" PRIMARY KEY ("id")
);

CREATE TABLE "migration_upload_chunks" (
    "upload_id" UUID NOT NULL,
    "index" INTEGER NOT NULL,
    "bytes" BYTEA NOT NULL,

    CONSTRAINT "migration_upload_chunks_index_check" CHECK ("index" >= 0),
    CONSTRAINT "migration_upload_chunks_pkey" PRIMARY KEY ("upload_id","index")
);

-- At most one open or committed session per restore ID and account (supersession, idempotency).
CREATE UNIQUE INDEX "migration_uploads_restore_key" ON "migration_uploads"("account_id", "restore_id") WHERE "state" IN ('open', 'committed');
CREATE INDEX "migration_uploads_state_expires_at_idx" ON "migration_uploads"("state", "expires_at");
CREATE INDEX "migration_uploads_account_id_created_at_idx" ON "migration_uploads"("account_id", "created_at");

ALTER TABLE "migration_uploads" ADD CONSTRAINT "migration_uploads_account_id_fkey" FOREIGN KEY ("account_id") REFERENCES "accounts"("id") ON DELETE CASCADE ON UPDATE NO ACTION;
ALTER TABLE "migration_upload_chunks" ADD CONSTRAINT "migration_upload_chunks_upload_id_fkey" FOREIGN KEY ("upload_id") REFERENCES "migration_uploads"("id") ON DELETE CASCADE ON UPDATE NO ACTION;

COMMIT;

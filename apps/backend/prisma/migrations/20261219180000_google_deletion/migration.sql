-- Expand account ownership beyond passwords. Leave unclaimed V3-03 accounts intact.
BEGIN;

ALTER TABLE "accounts" ADD COLUMN "email" TEXT, ADD COLUMN "purge_at" TIMESTAMPTZ(3);
UPDATE "accounts" AS a SET "email" = p."email" FROM "password_identities" AS p WHERE a."id" = p."account_id";
CREATE UNIQUE INDEX "accounts_email_key" ON "accounts"("email");
CREATE INDEX "accounts_purge_at_idx" ON "accounts"("purge_at");

CREATE TABLE "google_identities" (
    "sub" TEXT NOT NULL,
    "account_id" UUID NOT NULL,
    CONSTRAINT "google_identities_pkey" PRIMARY KEY ("sub"),
    CONSTRAINT "google_identities_account_id_fkey" FOREIGN KEY ("account_id") REFERENCES "accounts"("id") ON DELETE CASCADE ON UPDATE CASCADE
);

CREATE UNIQUE INDEX "google_identities_account_id_key" ON "google_identities"("account_id");

CREATE TABLE "google_nonces" (
    "token_hash" TEXT NOT NULL,
    "purpose" TEXT NOT NULL,
    "session_hash" TEXT,
    "expires_at" TIMESTAMPTZ(3) NOT NULL,
    CONSTRAINT "google_nonces_pkey" PRIMARY KEY ("token_hash")
);

CREATE INDEX "google_nonces_expires_at_idx" ON "google_nonces"("expires_at");

CREATE TABLE "deleted_sessions" (
    "token_hash" TEXT NOT NULL,
    "account_id" UUID NOT NULL,
    CONSTRAINT "deleted_sessions_pkey" PRIMARY KEY ("token_hash"),
    CONSTRAINT "deleted_sessions_account_id_fkey" FOREIGN KEY ("account_id") REFERENCES "accounts"("id") ON DELETE CASCADE ON UPDATE CASCADE
);

CREATE INDEX "deleted_sessions_account_id_idx" ON "deleted_sessions"("account_id");

CREATE TABLE "cancellations" (
    "token_hash" TEXT NOT NULL,
    "account_id" UUID NOT NULL,
    "expires_at" TIMESTAMPTZ(3) NOT NULL,
    CONSTRAINT "cancellations_pkey" PRIMARY KEY ("token_hash"),
    CONSTRAINT "cancellations_account_id_fkey" FOREIGN KEY ("account_id") REFERENCES "accounts"("id") ON DELETE CASCADE ON UPDATE CASCADE
);

CREATE INDEX "cancellations_account_id_idx" ON "cancellations"("account_id");

COMMIT;

-- Authentication expands the V3-03 schema without rewriting any existing account.
BEGIN;

CREATE TABLE "password_identities" (
    "account_id" UUID NOT NULL,
    "email" TEXT NOT NULL,
    "password_hash" TEXT NOT NULL,
    CONSTRAINT "password_identities_pkey" PRIMARY KEY ("account_id"),
    CONSTRAINT "password_identities_account_id_fkey" FOREIGN KEY ("account_id") REFERENCES "accounts"("id") ON DELETE CASCADE ON UPDATE CASCADE
);

CREATE UNIQUE INDEX "password_identities_email_key" ON "password_identities"("email");

CREATE TABLE "pending_registrations" (
    "email" TEXT NOT NULL,
    "password_hash" TEXT NOT NULL,
    CONSTRAINT "pending_registrations_pkey" PRIMARY KEY ("email")
);

CREATE TABLE "email_challenges" (
    "email_key" TEXT NOT NULL,
    "purpose" TEXT NOT NULL,
    "code_hash" TEXT,
    "expires_at" TIMESTAMPTZ(3) NOT NULL,
    "attempts" INTEGER NOT NULL,
    "locked_until" TIMESTAMPTZ(3),
    "code_history" TEXT[],
    "sent_at" TIMESTAMPTZ(3)[],
    "failed_at" TIMESTAMPTZ(3)[],
    CONSTRAINT "email_challenges_pkey" PRIMARY KEY ("email_key", "purpose")
);

CREATE INDEX "email_challenges_expires_at_idx" ON "email_challenges"("expires_at");

CREATE TABLE "devices" (
    "installation_id" UUID NOT NULL,
    "account_id" UUID NOT NULL,
    CONSTRAINT "devices_pkey" PRIMARY KEY ("installation_id"),
    CONSTRAINT "devices_account_id_fkey" FOREIGN KEY ("account_id") REFERENCES "accounts"("id") ON DELETE CASCADE ON UPDATE CASCADE
);

CREATE INDEX "devices_account_id_idx" ON "devices"("account_id");

CREATE TABLE "sessions" (
    "installation_id" UUID NOT NULL,
    "token_hash" TEXT NOT NULL,
    "created_at" TIMESTAMPTZ(3) NOT NULL,
    "renewed_at" TIMESTAMPTZ(3) NOT NULL,
    "expires_at" TIMESTAMPTZ(3) NOT NULL,
    "absolute_expires_at" TIMESTAMPTZ(3) NOT NULL,
    CONSTRAINT "sessions_pkey" PRIMARY KEY ("installation_id"),
    CONSTRAINT "sessions_installation_id_fkey" FOREIGN KEY ("installation_id") REFERENCES "devices"("installation_id") ON DELETE CASCADE ON UPDATE CASCADE
);

CREATE UNIQUE INDEX "sessions_token_hash_key" ON "sessions"("token_hash");

CREATE TABLE "auth_limits" (
    "key" TEXT NOT NULL,
    "hits" TIMESTAMPTZ(3)[],
    "expires_at" TIMESTAMPTZ(3) NOT NULL,
    CONSTRAINT "auth_limits_pkey" PRIMARY KEY ("key")
);

CREATE INDEX "auth_limits_expires_at_idx" ON "auth_limits"("expires_at");

COMMIT;

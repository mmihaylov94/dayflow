-- The backend owns its schema.
CREATE TABLE "accounts" ("id" UUID NOT NULL DEFAULT gen_random_uuid(), CONSTRAINT "accounts_pkey" PRIMARY KEY ("id"));

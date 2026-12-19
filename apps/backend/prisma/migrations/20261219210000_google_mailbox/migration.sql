-- Registration methods share the same verification limits. Existing rows
-- have no Google binding and retain their current codes and rolling windows.
BEGIN;

ALTER TABLE "email_challenges"
    ADD COLUMN "google_attempt_hash" TEXT,
    ADD COLUMN "google_email" TEXT,
    ADD COLUMN "google_sub" TEXT,
    ADD COLUMN "google_installation_id" UUID;

CREATE UNIQUE INDEX "email_challenges_google_attempt_hash_key" ON "email_challenges"("google_attempt_hash");

COMMIT;

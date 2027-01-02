-- 3.1.0: outcome goals, the per-account minimum sync protocol and account names (D-218, D-219, D-226).
-- Expand only: new nullable or defaulted columns, so the previous backend version keeps working on
-- this schema until an account is raised to protocol 2. Existing rows are not rewritten.
BEGIN;

-- Outcome goals. Every other goal kind keeps these defaults (rule G4, checked by the service).
ALTER TABLE "goals"
    ADD COLUMN "status" TEXT NOT NULL DEFAULT 'active',
    ADD COLUMN "description" TEXT,
    ADD COLUMN "plan" TEXT,
    ADD COLUMN "start_date" DATE,
    ADD COLUMN "target_date" DATE;

-- The lowest Dayflow-Sync-Protocol the account accepts. Raised by the commit that first stores
-- protocol 2 data and never lowered.
ALTER TABLE "account_sync"
    ADD COLUMN "min_protocol" INTEGER NOT NULL DEFAULT 1,
    ADD CONSTRAINT "account_sync_min_protocol_check" CHECK ("min_protocol" >= 1);

-- Names are shown only. They are never unique and never identify an account.
ALTER TABLE "accounts" ADD COLUMN "display_name" TEXT;
ALTER TABLE "pending_registrations" ADD COLUMN "display_name" TEXT;
ALTER TABLE "email_challenges" ADD COLUMN "google_name" TEXT;

COMMIT;

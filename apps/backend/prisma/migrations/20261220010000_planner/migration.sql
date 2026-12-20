-- Expand only. All planner IDs, including the fixed category seeds, are account-local.
-- Ordered rows compare both fractional keys and ID ties by byte. The final digit
-- cannot be the minimum digit, leaving room before every generated key.
-- Rules with grandfathered exceptions are checked in the domain on affected changes.
BEGIN;

CREATE TABLE "categories" (
    "account_id" UUID NOT NULL,
    "id" TEXT COLLATE "C" NOT NULL,
    "name" TEXT NOT NULL,
    "name_key" TEXT COLLATE "C" NOT NULL,
    "icon" TEXT NOT NULL,
    "color" TEXT NOT NULL DEFAULT 'plum',
    "sort_key" TEXT COLLATE "C" NOT NULL CONSTRAINT "categories_sort_check" CHECK ("sort_key" ~ '^[0-9A-Za-z]*[1-9A-Za-z]$'),
    "created_at" TIMESTAMPTZ(3) NOT NULL,
    "updated_at" TIMESTAMPTZ(3) NOT NULL DEFAULT CURRENT_TIMESTAMP,
    "origin_device_id" UUID NOT NULL,
    "revision" BIGINT NOT NULL,

    CONSTRAINT "categories_pkey" PRIMARY KEY ("account_id","id")
);

CREATE TABLE "goals" (
    "account_id" UUID NOT NULL,
    "id" TEXT NOT NULL,
    "name" TEXT NOT NULL,
    "kind" TEXT NOT NULL,
    "target_hundredths" BIGINT NOT NULL,
    "current_hundredths" BIGINT NOT NULL,
    "unit" TEXT,
    "created_at" TIMESTAMPTZ(3) NOT NULL,
    "updated_at" TIMESTAMPTZ(3) NOT NULL DEFAULT CURRENT_TIMESTAMP,
    "origin_device_id" UUID NOT NULL,
    "revision" BIGINT NOT NULL,

    CONSTRAINT "goals_pkey" PRIMARY KEY ("account_id","id")
);

CREATE TABLE "task_series" (
    "account_id" UUID NOT NULL,
    "id" TEXT NOT NULL,
    "chain_id" TEXT NOT NULL,
    "title" TEXT NOT NULL,
    "category_id" TEXT COLLATE "C" NOT NULL,
    "notes" TEXT,
    "repeat_rule" TEXT NOT NULL,
    "anchor_date" DATE NOT NULL,
    "start_date" DATE NOT NULL,
    "until_date" DATE,
    "generated_through" DATE NOT NULL,
    "reminder_offset_days" INTEGER,
    "reminder_time" TEXT,
    "content_mode" TEXT NOT NULL DEFAULT 'notes',
    "weekdays" TEXT,
    "due_offset_days" INTEGER,
    "priority" TEXT NOT NULL DEFAULT 'medium',
    "planned_time" TEXT,
    "end_count" INTEGER,
    "created_at" TIMESTAMPTZ(3) NOT NULL,
    "updated_at" TIMESTAMPTZ(3) NOT NULL DEFAULT CURRENT_TIMESTAMP,
    "origin_device_id" UUID NOT NULL,
    "revision" BIGINT NOT NULL,

    CONSTRAINT "task_series_pkey" PRIMARY KEY ("account_id","id")
);

CREATE TABLE "tasks" (
    "account_id" UUID NOT NULL,
    "id" TEXT NOT NULL,
    "title" TEXT NOT NULL,
    "category_id" TEXT COLLATE "C" NOT NULL,
    "notes" TEXT,
    "week_start" DATE,
    "completed_at" TIMESTAMPTZ(3),
    "due_date" DATE,
    "series_id" TEXT,
    "occurrence_date" DATE,
    "reminder_at" TEXT,
    "reopened_at" TIMESTAMPTZ(3),
    "content_mode" TEXT NOT NULL DEFAULT 'notes',
    "priority" TEXT NOT NULL DEFAULT 'medium',
    "planned_time" TEXT,
    "goal_id" TEXT,
    "created_at" TIMESTAMPTZ(3) NOT NULL,
    "updated_at" TIMESTAMPTZ(3) NOT NULL DEFAULT CURRENT_TIMESTAMP,
    "origin_device_id" UUID NOT NULL,
    "revision" BIGINT NOT NULL,

    CONSTRAINT "tasks_occurrence_check" CHECK ("series_id" IS NULL OR "occurrence_date" IS NOT NULL),
    CONSTRAINT "tasks_pkey" PRIMARY KEY ("account_id","id")
);

CREATE TABLE "task_checklist_items" (
    "account_id" UUID NOT NULL,
    "id" TEXT COLLATE "C" NOT NULL,
    "task_id" TEXT NOT NULL,
    "title" TEXT NOT NULL,
    "sort_key" TEXT COLLATE "C" NOT NULL CONSTRAINT "task_checklist_items_sort_check" CHECK ("sort_key" ~ '^[0-9A-Za-z]*[1-9A-Za-z]$'),
    "checked_at" TIMESTAMPTZ(3),
    "checked_by_completion" BOOLEAN NOT NULL DEFAULT false,
    "source_list_id" TEXT,
    "source_item_id" TEXT,
    "created_at" TIMESTAMPTZ(3) NOT NULL,
    "updated_at" TIMESTAMPTZ(3) NOT NULL DEFAULT CURRENT_TIMESTAMP,
    "origin_device_id" UUID NOT NULL,
    "revision" BIGINT NOT NULL,

    CONSTRAINT "task_checklist_items_pkey" PRIMARY KEY ("account_id","id")
);

CREATE TABLE "series_checklist_items" (
    "account_id" UUID NOT NULL,
    "id" TEXT COLLATE "C" NOT NULL,
    "series_id" TEXT NOT NULL,
    "title" TEXT NOT NULL,
    "sort_key" TEXT COLLATE "C" NOT NULL CONSTRAINT "series_checklist_items_sort_check" CHECK ("sort_key" ~ '^[0-9A-Za-z]*[1-9A-Za-z]$'),
    "source_list_id" TEXT,
    "source_item_id" TEXT,
    "created_at" TIMESTAMPTZ(3) NOT NULL,
    "updated_at" TIMESTAMPTZ(3) NOT NULL DEFAULT CURRENT_TIMESTAMP,
    "origin_device_id" UUID NOT NULL,
    "revision" BIGINT NOT NULL,

    CONSTRAINT "series_checklist_items_pkey" PRIMARY KEY ("account_id","id")
);

CREATE TABLE "lists" (
    "account_id" UUID NOT NULL,
    "id" TEXT NOT NULL,
    "name" TEXT NOT NULL,
    "kind" TEXT NOT NULL,
    "created_at" TIMESTAMPTZ(3) NOT NULL,
    "updated_at" TIMESTAMPTZ(3) NOT NULL DEFAULT CURRENT_TIMESTAMP,
    "origin_device_id" UUID NOT NULL,
    "revision" BIGINT NOT NULL,

    CONSTRAINT "lists_pkey" PRIMARY KEY ("account_id","id")
);

CREATE TABLE "list_items" (
    "account_id" UUID NOT NULL,
    "id" TEXT COLLATE "C" NOT NULL,
    "list_id" TEXT NOT NULL,
    "title" TEXT NOT NULL,
    "sort_key" TEXT COLLATE "C" NOT NULL CONSTRAINT "list_items_sort_check" CHECK ("sort_key" ~ '^[0-9A-Za-z]*[1-9A-Za-z]$'),
    "checked_at" TIMESTAMPTZ(3),
    "linked_task_id" TEXT,
    "created_at" TIMESTAMPTZ(3) NOT NULL,
    "updated_at" TIMESTAMPTZ(3) NOT NULL DEFAULT CURRENT_TIMESTAMP,
    "origin_device_id" UUID NOT NULL,
    "revision" BIGINT NOT NULL,

    CONSTRAINT "list_items_pkey" PRIMARY KEY ("account_id","id")
);

CREATE TABLE "tombstones" (
    "account_id" UUID NOT NULL,
    "id" TEXT NOT NULL,
    "entity" TEXT NOT NULL,
    "reason" TEXT NOT NULL,
    "replaced_by" TEXT,
    "deleted_at" TIMESTAMPTZ(3) NOT NULL DEFAULT CURRENT_TIMESTAMP,
    "revision" BIGINT NOT NULL,

    CONSTRAINT "tombstones_entity_check" CHECK ("entity" IN (
        'categories', 'goals', 'task_series', 'tasks', 'task_checklist_items', 'series_checklist_items', 'lists', 'list_items'
    )),
    CONSTRAINT "tombstones_reason_check" CHECK ("reason" IN ('deleted', 'replaced')),
    CONSTRAINT "tombstones_replacement_check" CHECK (
        "replaced_by" IS NULL OR ("entity" = 'categories' AND "replaced_by" <> "id")
    ),
    CONSTRAINT "tombstones_pkey" PRIMARY KEY ("account_id","entity","id")
);

CREATE INDEX "categories_account_id_revision_idx" ON "categories"("account_id", "revision");
CREATE INDEX "categories_account_id_sort_key_id_idx" ON "categories"("account_id", "sort_key", "id");
CREATE UNIQUE INDEX "categories_account_id_name_key_key" ON "categories"("account_id", "name_key");
CREATE INDEX "goals_account_id_revision_idx" ON "goals"("account_id", "revision");
CREATE INDEX "task_series_account_id_revision_idx" ON "task_series"("account_id", "revision");
CREATE INDEX "task_series_account_id_category_id_idx" ON "task_series"("account_id", "category_id");
CREATE INDEX "task_series_account_id_chain_id_start_date_idx" ON "task_series"("account_id", "chain_id", "start_date");
CREATE INDEX "tasks_account_id_revision_idx" ON "tasks"("account_id", "revision");
CREATE INDEX "tasks_account_id_category_id_idx" ON "tasks"("account_id", "category_id");
CREATE INDEX "tasks_account_id_goal_id_completed_at_idx" ON "tasks"("account_id", "goal_id", "completed_at");
CREATE UNIQUE INDEX "tasks_account_id_series_id_occurrence_date_key" ON "tasks"("account_id", "series_id", "occurrence_date");
CREATE INDEX "task_checklist_items_account_id_revision_idx" ON "task_checklist_items"("account_id", "revision");
CREATE INDEX "task_checklist_items_account_id_task_id_sort_key_id_idx" ON "task_checklist_items"("account_id", "task_id", "sort_key", "id");
CREATE INDEX "series_checklist_items_account_id_revision_idx" ON "series_checklist_items"("account_id", "revision");
CREATE INDEX "series_checklist_items_account_id_series_id_sort_key_id_idx" ON "series_checklist_items"("account_id", "series_id", "sort_key", "id");
CREATE INDEX "lists_account_id_revision_idx" ON "lists"("account_id", "revision");
CREATE INDEX "list_items_account_id_revision_idx" ON "list_items"("account_id", "revision");
CREATE INDEX "list_items_account_id_list_id_sort_key_id_idx" ON "list_items"("account_id", "list_id", "sort_key", "id");
CREATE UNIQUE INDEX "list_items_account_id_linked_task_id_key" ON "list_items"("account_id", "linked_task_id");
CREATE INDEX "tombstones_account_id_revision_idx" ON "tombstones"("account_id", "revision");
CREATE INDEX "tombstones_account_id_deleted_at_idx" ON "tombstones"("account_id", "deleted_at");

ALTER TABLE "categories" ADD CONSTRAINT "categories_account_id_fkey" FOREIGN KEY ("account_id") REFERENCES "accounts"("id") ON DELETE CASCADE ON UPDATE NO ACTION;
ALTER TABLE "goals" ADD CONSTRAINT "goals_account_id_fkey" FOREIGN KEY ("account_id") REFERENCES "accounts"("id") ON DELETE CASCADE ON UPDATE NO ACTION;
ALTER TABLE "task_series" ADD CONSTRAINT "task_series_account_id_fkey" FOREIGN KEY ("account_id") REFERENCES "accounts"("id") ON DELETE CASCADE ON UPDATE NO ACTION;
ALTER TABLE "task_series" ADD CONSTRAINT "task_series_account_id_category_id_fkey" FOREIGN KEY ("account_id", "category_id") REFERENCES "categories"("account_id", "id") ON DELETE NO ACTION ON UPDATE NO ACTION;
ALTER TABLE "tasks" ADD CONSTRAINT "tasks_account_id_fkey" FOREIGN KEY ("account_id") REFERENCES "accounts"("id") ON DELETE CASCADE ON UPDATE NO ACTION;
ALTER TABLE "tasks" ADD CONSTRAINT "tasks_account_id_category_id_fkey" FOREIGN KEY ("account_id", "category_id") REFERENCES "categories"("account_id", "id") ON DELETE NO ACTION ON UPDATE NO ACTION;
ALTER TABLE "tasks" ADD CONSTRAINT "tasks_account_id_series_id_fkey" FOREIGN KEY ("account_id", "series_id") REFERENCES "task_series"("account_id", "id") ON DELETE NO ACTION ON UPDATE NO ACTION;
ALTER TABLE "tasks" ADD CONSTRAINT "tasks_account_id_goal_id_fkey" FOREIGN KEY ("account_id", "goal_id") REFERENCES "goals"("account_id", "id") ON DELETE NO ACTION ON UPDATE NO ACTION;
ALTER TABLE "task_checklist_items" ADD CONSTRAINT "task_checklist_items_account_id_fkey" FOREIGN KEY ("account_id") REFERENCES "accounts"("id") ON DELETE CASCADE ON UPDATE NO ACTION;
ALTER TABLE "task_checklist_items" ADD CONSTRAINT "task_checklist_items_account_id_task_id_fkey" FOREIGN KEY ("account_id", "task_id") REFERENCES "tasks"("account_id", "id") ON DELETE NO ACTION ON UPDATE NO ACTION;
ALTER TABLE "series_checklist_items" ADD CONSTRAINT "series_checklist_items_account_id_fkey" FOREIGN KEY ("account_id") REFERENCES "accounts"("id") ON DELETE CASCADE ON UPDATE NO ACTION;
ALTER TABLE "series_checklist_items" ADD CONSTRAINT "series_checklist_items_account_id_series_id_fkey" FOREIGN KEY ("account_id", "series_id") REFERENCES "task_series"("account_id", "id") ON DELETE NO ACTION ON UPDATE NO ACTION;
ALTER TABLE "lists" ADD CONSTRAINT "lists_account_id_fkey" FOREIGN KEY ("account_id") REFERENCES "accounts"("id") ON DELETE CASCADE ON UPDATE NO ACTION;
ALTER TABLE "list_items" ADD CONSTRAINT "list_items_account_id_fkey" FOREIGN KEY ("account_id") REFERENCES "accounts"("id") ON DELETE CASCADE ON UPDATE NO ACTION;
ALTER TABLE "list_items" ADD CONSTRAINT "list_items_account_id_list_id_fkey" FOREIGN KEY ("account_id", "list_id") REFERENCES "lists"("account_id", "id") ON DELETE NO ACTION ON UPDATE NO ACTION;
ALTER TABLE "list_items" ADD CONSTRAINT "list_items_account_id_linked_task_id_fkey" FOREIGN KEY ("account_id", "linked_task_id") REFERENCES "tasks"("account_id", "id") ON DELETE NO ACTION ON UPDATE NO ACTION;
ALTER TABLE "tombstones" ADD CONSTRAINT "tombstones_account_id_fkey" FOREIGN KEY ("account_id") REFERENCES "accounts"("id") ON DELETE CASCADE ON UPDATE NO ACTION;

COMMIT;

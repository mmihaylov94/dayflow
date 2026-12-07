R1 is fixed: schema 7 is back exactly as it was at 0496a0d, and the new column now arrives in version 8. Host tests and `checkSharedSources` pass. The commit is **`cbc6296`** on `wip/task-flows-a1`, on top of `62112c5`. Not pushed, no attribution lines. I didn't touch `task/Recurrence.kt` or its callers.

**Schema**
- **v7:** `schemas/app.dayflow.data.DayflowDatabase/7.json` is restored from 0496a0d; `git diff 0496a0d` on it is empty. Its identity hash is `cb7f832b266f6dc6d5ce32689c7187e6` again, and the build left it alone.
- **v8:** `DayflowDatabase` is now version 8 with `AutoMigration(from = 7, to = 8)`. The 6→7 migration and its spec are unchanged.
- **8.json** was exported by the build. Its identity hash is **`91c3c18ef7812ce81128d6f24ad0c9dc`**. That is the same hash the in-place v7 had, because the schema content is identical; only the version number differs. Against 7.json it differs only in:
  - the version and identity hash;
  - `` `checklist_pending` INTEGER NOT NULL DEFAULT 0 `` in the `editor_draft` create statement, plus its field entry;
  - the hash in the setup query.

**Files changed** (under `C:/Users/mmiha/Programming/dayflow-task-flows-a1/apps/mobile/composeApp/`)
- `schemas/app.dayflow.data.DayflowDatabase/7.json` (restored) and `8.json` (new).
- `src/commonMain/kotlin/app/dayflow/data/DayflowDatabase.kt`: version 8, the 7→8 migration, and a "Version 8" KDoc entry saying v7 was published and is never changed in place.
- `src/commonMain/kotlin/app/dayflow/data/EditorDraftEntities.kt`: KDoc now says the column is new in v8 and that a version 7 row reads as not pending.
- New `src/androidHostTest/kotlin/app/dayflow/data/TaskMigrationV8Test.kt`, with five tests. It follows the existing style: the old file is built from the committed JSON with the old hash, so Room validates the migration on open.
  - A v7 file holding an edit draft with two items migrates to user_version 8. The draft loads with every field and both items in order, `checklistPending` is false, and the column reads 0.
  - The migrated file can then save and load a pending draft.
  - A v6 file reaches version 8 with empty draft tables and the column present as INTEGER NOT NULL DEFAULT 0.
  - 8.json contains the column (the `checklist_pending` schema assertion moved here).
  - 7.json keeps the published hash and has no `checklist_pending`.
- `TaskMigrationV7Test.kt`: `checklist_pending` removed from the v7 schema assertion, and the KDoc now points to the V8 test.

**Changed expectations** (all from the version bump, the same way the v7 bump updated these tests)
- **Current version, 7 → 8:** `assertEquals(7L, userVersion(name))` became `8L` in:
  - `TaskMigrationTest`, `TaskMigrationV3Test`, `TaskMigrationV4Test`, `TaskMigrationV6Test` (two places), `TaskMigrationV7Test` and `ListMigrationV5Test`.
  - In `TaskMigrationV7Test` I also renamed `…AndReachesVersionSeven` to `…AndReachesVersionEight`.
  - The "reaches v7" comments now say v8.
- **Newer-file downgrade check:** in `TaskMigrationV3Test`, `TaskMigrationV6Test` and `ListMigrationV5Test`, the simulated newer file moves from `user_version = 8` to `9`. The expected error moves from "from 8 to 7" to "from 9 to 8", and the kept user_version from 8 to 9. The "(7) + 1" comments now say "(8) + 1".

**Checks:** `./gradlew.bat :composeApp:testAndroidHostTest :composeApp:checkSharedSources`, BUILD SUCCESSFUL.
- Host tests: 1684, 0 failures, 0 errors, 0 skipped.
- Per class:

| Class | Tests passed |
|---|---|
| TaskMigrationV8Test | 5/5 |
| TaskMigrationV7Test | 5/5 |
| TaskMigrationV6Test | 19/19 |
| TaskMigrationV3Test | 13/13 |
| TaskMigrationV4Test | 5/5 |
| TaskMigrationTest | 6/6 |
| ListMigrationV5Test | 10/10 |
| RoomEditorDraftStoreTest | 9/9 |

- `checkSharedSources` came back UP-TO-DATE in that run, so I reran it alone with `--rerun`: BUILD SUCCESSFUL.

**Not done:** the device check of upgrading from a 0496a0d install to the new build, which R1 assigns separately, has not been run.

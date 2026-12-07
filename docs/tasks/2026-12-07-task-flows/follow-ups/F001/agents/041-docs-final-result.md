The F001 final-pass documentation is applied. Nothing is committed, and I did not touch the task audit folder or run any checks.

**`docs/DECISIONS.md`**
- **D-65:** option rows now stack into fewer equal columns when an option's longest word would not fit. A word is never broken, but a label may wrap between words.
- **D-66:** the tables are v7 and the `checklist_pending` column is v8. It also records the device result: an edited title was restored after force-stop and cleared by Discard on the Pixel_8 emulator (API 36). A slow or failed load stays host-tested only.
- **D-67:**
  - "Moves with its deadline and reminder" is now exact in both places it appeared.
  - The Reminders (F001) rule is now the R3 rule: the time is always as entered, and the date is explicit only when it differs from the stored date.
  - An inherited date moves with the row: on a split, k weeks if dated and D→S if undated; on a start path, k weeks if undated and always with the deadline if dated.
  - It also records that the explicit case was checked on the device and the time-only case is host-tested.
- **D-69:** the "not yet run" line is replaced with the Pixel_8 (API 36) prototype comparison in en-US, en-GB and bg-BG. API 26 and 32 are listed as not run for F001.
- **D-68:** unchanged. It does not state the template rule.
- **P-34 (27):** now says an undated reminder is kept only when its date was picked. It adds that the editor and storage agree and that it is reported to the owner.
- **P-35:** retitled "Schemas v7 and v8".
  - The v7 hash is back to `cb7f832b266f6dc6d5ce32689c7187e6`, as published at 0496a0d.
  - The `checklist_pending` column moved to a v8 paragraph, with `AutoMigration(7, 8)` and hash `91c3c18ef7812ce81128d6f24ad0c9dc`.
  - The newer-version stamp is now 9, and the 1 to 8 chain and `TaskMigrationV8Test` are named.
  - It adds the API 36 upgrade from v6 and "Not yet run: upgrade from the published 0496a0d build".

**`docs/V1_SPEC.md`**
- **Status line:** schema v8 with v7 as published, the F001 device results, and the not-run list. It says the full device suite passed except one environment-gated class that the coordinator re-runs.
- **AC-TF30:** the reminder wording follows R3.
- **AC-TF35:** adds 7→8, the unchanged `7.json`, the 1 to 8 chain and the device upgrade results.
- **AC-TF40:** also checked manually on API 36.
- **AC-TF41:** the option-row stacking is added, and the "written but not run" sentence is replaced with the light, dark and 360 dp / 200% checks. The stacking change itself is marked host-tested only.
- **AC-TF42:** now states the R3 rule, a time-only example (Tue 15 Dec 10:00, then Thu 17 Dec 10:00) and the device result.

**`docs/DATA_MODEL.md`**
- **Version and hashes:** the status line says v8, and the migration policy says "version 8", `1.json` to `8.json`, with the v7 and v8 hashes.
- **Migration bullets:** the 6→7 bullet's chain text says 1 to 8, and a new 7→8 bullet is added. The 5→6 bullet's newer-file stamp is now 9.
- **Draft table:** the `checklist_pending` row is marked "added in v8".
- **Reminder text:** the Relocation k, Splits and Reminder template rows follow R3. The template row now says a time-only change counts as changed.

**`docs/ARCHITECTURE.md`**
- **Migrations:** adds `AutoMigration(7, 8)`.
- **Draft bullet:** marks `checklist_pending` as schema v8.
- **Repeat pills bullet:** adds the `ChoicePillRow` and `choiceColumns` stacking.

**`docs/DESIGN.md`**
- **Status line:** schema v8.
- **F001 sentence:** replaced with the API 36 device checks and the audit evidence path. It also says the option-row stacking is host-tested and that API 26 and 32 were not run.

**`README.md`, `AGENTS.md`, `CLAUDE.md`, `docs/ROADMAP.md`**
- **Ranges and schema:** D-59 to D-69, D-37 to D-69, schema v8 and "older APK cannot open a v8 database".
- **F001 status:** a short line added to README, CLAUDE and ROADMAP (the F001 pass was on API 36; README also lists the locales and themes).

**Not reconciled or left alone**
- The v8 upgrade from the published 0496a0d build on a device is marked "Not yet run". Report 037 says R1 assigns that check separately, and the evidence file does not cover it.
- `docs/V1_SPEC.md` AC-86 still says "a file stamped version 7 fails". It is a historical v6-era criterion, so I left it.
- `docs/V1_SPEC.md` line 207 and `docs/DECISIONS.md` lines 104 and 106 mention "newer-version" stamps in the P-30 era, and I did not change them.
- The environment-gated device class is not named in the evidence file. The wording is the coordinator's.
- I did not verify the P-34 item (26) wording about "ч." against R4's KDoc fix, though the evidence table agrees with it.

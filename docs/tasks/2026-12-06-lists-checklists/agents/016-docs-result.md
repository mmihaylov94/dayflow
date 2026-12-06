All D012 patches are applied with the amendments, and no file under `apps/` or `docs/tasks/` was touched.

**Files changed**
- `AGENTS.md`, `CLAUDE.md`, `README.md`
- `docs/DECISIONS.md`, `ROADMAP.md`, `PRODUCT_SPEC.md`, `V1_SPEC.md`, `DATA_MODEL.md`, `ARCHITECTURE.md`, `DESIGN.md`

**Patches that did not apply verbatim**
- All applied as drafted.
- The DESIGN shortcut-row edit used the fallback anchor (`with a history icon. Spoken as`), because the quote characters differed.
- Edits were applied one per file per round.

**Where each amendment landed**
1. **List delete text by kind:** D-46, P-31 (9), AC-58, AC-65, the V1_SPEC Deletion paragraph, and the DESIGN "Dialogs" row.
2. **Keyboard hiding the pinned buttons:** P-31 (6), the V1_SPEC Trips paragraph, and the DESIGN rows for "Shopping list or Checklist detail, no trip", "Trip, preparing" and "Trip, in progress".
3. **Spoken ", bought" / ", done":** AC-75 and the DESIGN "Trip, preparing" row.
4. **Precondition failures post nothing:** P-31 (9), the ARCHITECTURE ViewModel paragraph, and the DESIGN "Messages" row.
5. **DESIGN placeholder:** replaced with your exact sentence. The link `tasks/2026-12-06-lists-checklists/evidence/002-device.md` is correct relative to `docs/`.
6. **Known limitations:** new P-31 item (11).
7. **Wording:** Lists stay "three parts" of milestone v1.1.

**`ListMigrationV5Test`:** I read it and rewrote the DATA_MODEL 4→5 bullet to match. It builds a v4 file from `4.json` and checks every row, the empty tables and their unique links, a reopen, and a newer-version (6) downgrade failure. `TaskMigrationV3Test` also stamps 6.

**Claims I could not verify**
- `evidence/002-device.md` does not exist yet (only `001-content.json`), so the DESIGN link is dead until you create it.
- I did not re-read the code for repair round 1, so amendments 1–4 are written from your description.
- The `App` parameter order and the `AndroidTaskStorage` details are still unchecked (carried over from my draft).

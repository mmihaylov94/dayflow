Assignment: D016, dayflow-docs-updater, W-docs, resume of D012, docs (APPLY)

Goal: apply your D012 draft patch (saved verbatim at `docs/tasks/2026-12-06-lists-checklists/agents/012-docs-result.md`) to the files it names, with the amendments below. Done when every patch is applied with the amendments, and AGENTS.md, CLAUDE.md, README and the specs are consistent with each other.

Amendments. These come from repair round 1 (`reviews/002-code.md`), which implementer B is applying to the code now with exactly these behaviours:
1. **List delete text by kind (finding 5).** "Scheduled tasks stay in your planner." appears only when deleting a **List**.
   - A Shopping list or Checklist reads "Delete “{name}”? Its items will be deleted.", plus "The trip in progress will be discarded." when it has a trip.
   - Update this in P-31 (9), AC-58, D-46 ("The item and list delete dialogs say…" becomes: the item dialog and a List's delete dialog say the scheduled task(s) stay), AC-65 ("Both of those dialogs say the task stays" stays true only for a List) and the DESIGN "Dialogs" row.
2. **Keyboard (E1).** While the keyboard is open, the pinned action buttons are hidden and return when it closes: "Start shopping"/"Start", "Change items"/"Finish trip"/"Finish", and "Start shopping trip"/"Start checklist". The text field stays visible. Add this to P-31 (6) and to the DESIGN rows "Trip, preparing", "Trip, in progress" and "Shopping list or Checklist detail, no trip".
3. **Spoken name (finding 2).** A bought row while preparing is spoken with ", bought" (Checklist: ", done") appended, for example "Bread, selected for this trip, bought". Add this to the DESIGN "Trip, preparing" row and to AC-75.
4. **Failed preconditions (finding 4).** A write rejected by a precondition (for example a move against a stale position) posts no Retry snackbar; the screen shows the stored state again. Add this to P-31 (9) and to the ARCHITECTURE ViewModel paragraph ("any other failure posts a message with Retry" becomes "any other storage failure…; a precondition failure posts nothing").
5. **DESIGN placeholder.** Replace `<<DEVICE-EVIDENCE>>` with exactly: `Emulator acceptance (API 36, with the groceries example also on API 26) is recorded in the task audit's [device evidence](tasks/2026-12-06-lists-checklists/evidence/002-device.md); spoken TalkBack was not run.` Check the relative link from docs/DESIGN.md.
6. **Known limitations, added to P-31 as a new item (11):**
   - At 200% text, "Change items" wraps to two lines next to "Finish trip".
   - Show on "Scheduled in…" while a task editor is open switches the week under the editor, as the existing "Saved to {week}" Show does.
   - Identical titles within one import selection collapse silently; the snackbar counts only titles already on the list.
7. **Wording.** Keep Lists described as part of milestone v1.1 ("three parts"), as drafted.

Also resolve your own unverified claim 2: read `ListMigrationV5Test.kt` and adjust the DATA_MODEL sentence if it differs.

Ownership: AGENTS.md, CLAUDE.md, README.md and, under docs/, DECISIONS.md, ROADMAP.md, PRODUCT_SPEC.md, V1_SPEC.md, DATA_MODEL.md, ARCHITECTURE.md and DESIGN.md. Nothing under `apps/` or `docs/tasks/`. No commands.

Return (at most 250 words):
- The files changed.
- Any patch that did not apply verbatim, and how you adapted it.
- Where each amendment landed.
- Any remaining claim you could not verify.

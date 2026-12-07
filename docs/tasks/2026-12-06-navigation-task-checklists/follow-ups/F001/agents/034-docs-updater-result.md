# F001 proposed docs patch (draft, read only; nothing edited)

I found three sentences that state the split's content rule, and each one needs an edit. The first two are required. The third is optional, but I recommend it.

The grep for decision S-F1-1/S-F1-2 in `decisions.md` returned nothing, so I wrote the wording from your summary. I did not open `plan.md` or `002-product.diff`. Please check the wording against them before applying.

## Edits

### 1. `docs/DATA_MODEL.md`, the "Series template" bullet (about line 83)

**old_text**
```
A "This and following" split uses the draft when the mode or items changed, and otherwise copies the old piece's template.
```
**new_text**
```
A "This and following" split takes the series' content as one unit (content mode, notes and checklist items). It uses the draft's unit when the save changed the mode, the notes (notes mode) or the checklist structure compared with the stored row, and otherwise copies the old piece's unit. A title-only edit therefore keeps the series' notes, even when this occurrence's own notes were changed earlier with "This occurrence".
```

### 2. `docs/V1_SPEC.md`, AC-89

Apply two replacements inside the AC-89 row.

**2a. old_text**
```
a split that changes mode or items; otherwise a split copies the old piece's template)
```
**2a. new_text**
```
and a split, which takes the series' content mode, notes and checklist items as one unit: the draft's when the save changed the mode, the notes (notes mode) or the checklist, otherwise the old piece's)
```
The original opens with "(create with a repeat, adding a repeat, re-enabling a repeat, " and that stays. The result reads "(create with a repeat, adding a repeat, re-enabling a repeat, and a split, which takes ...)".

**2b. old_text**
```
After a "This and following" edit that changes only the due date, the new piece's occurrences carry the old template's items.
```
**2b. new_text**
```
After a "This and following" edit that changes only the due date, or only the title, the new piece's occurrences carry the old piece's notes and checklist items, even when this occurrence's notes were changed earlier with "This occurrence".
```

### 3. `docs/DECISIONS.md`, D-52 (optional)

**old_text**
```
"This and following" edits the template; a split discards ticks on the deleted future occurrences.
```
**new_text**
```
"This and following" edits the template; a split takes content mode, notes and checklist items as one unit (the draft's when the save changed one of them, otherwise the old piece's) and discards ticks on the deleted future occurrences.
```

## Checked, no change needed

| Place | Why |
| --- | --- |
| `DATA_MODEL.md` split row in "Series operations" (about line 63) | It describes chain, anchor, adoption and regeneration only. It states no content, notes or template rule. |
| `DATA_MODEL.md` "Reminder template" row (about line 64) | This is the reminder rule (the draft's reminder, and a deadline-only split keeps the old template). F001 does not change it. |
| `DATA_MODEL.md` first sentence of the "Series template" bullet and the `series_checklist_items` row | They cover create, add-repeat and re-enable. The draft is still the source there. |
| `DATA_MODEL.md` `task_series` table and Generation paragraph ("template for generated occurrences", "copies the series template") | They define what the template is, not who supplies it on a split. |
| `DATA_MODEL.md` `contentMode` row | It states only the stored mode. |
| `V1_SPEC.md` AC-28 and the Recurrence paragraph | These are general ("This and following changes it and later unfinished occurrences"). See the note below. |
| `V1_SPEC.md` AC-51 and AC-89's "A checklist-only edit updates the template" | They are unaffected. |
| `DECISIONS.md` D-36, P-22 and P-25 | P-22 is about chains. P-25 is about reminder templates. Neither states the notes or content rule. |
| `DESIGN.md` | It states no split rule. The Checklist mode paragraph covers only the editor and dialogs. |
| `ARCHITECTURE.md`, `PRODUCT_SPEC.md`, `ROADMAP.md`, `README.md`, `AGENTS.md`, `CLAUDE.md` | They state no split content rule. |

## One note on AC-28, no edit proposed

AC-28 says "This and following" changes the occurrence "and later unfinished occurrences". After F001 there is a narrow exception. A title-only edit of an occurrence whose notes were changed earlier with "This occurrence" keeps the series' notes for later occurrences (S-F1-2). The edit above in AC-89 states that exception. If you want it in AC-28 as well, append this to the end of that cell:
`*For notes, a split follows AC-89: later occurrences keep the series' notes unless this save changed them.*`

**Outcome:** Draft patch only. I edited no files and ran no commands. Each claim below was checked against the current working tree and the implementer reports. Device acceptance is left as a `[DEVICE-RESULT]` placeholder.

## Facts checked in code

| Claim | Evidence |
| --- | --- |
| `PlannerIcons` now holds 14 `ImageVector`s. | `PlannerIcons.kt` has Add, Check, ChevronLeft, ChevronRight, Delete, ExpandMore, Reopen, ArrowBack, Work, Eco, Event, ShoppingCart, AutoAwesome and FitnessCenter. P-12's "about ten" is stale. |
| Category icons and Back come from the outlined set. | Work uses `work_outline` v12 (T-07). The outlined `work` is identical to the filled one. Event v19, ShoppingCart v18, AutoAwesome v14, FitnessCenter v12 and ArrowBack v17 are outlined. |
| Controls remain filled. | Add, Check, chevrons, Delete, ExpandMore and Reopen are still the filled-set strings (header comment, implementer report 005). The chevrons have the same outline shape in both sets. |
| Eco is copied from the pinned SVG. | The `Eco` comment gives `src/action/eco/materialiconsoutlined/24px.svg` at commit `10ecc147…` (Apache 2.0). It is the only icon not taken from the Android Studio 2026.2.2 bundle. |
| Visible labels replace floating labels (T-06). | `TaskEditorScreen.kt` has a `LabeledField` for Title, Category and Notes with a 4 dp gap. The field's `hintText` carries the accessible name. The Week label already existed. |
| Snackbar clearance is implemented. | `WeeklyPlannerScreen.kt` measures the `SnackbarHost` height with `onSizeChanged`. It counts it only while `currentSnackbarData != null`. It adds it to the list's bottom padding and to the reveal clearance, which `RevealEffect` reads without restarting. |
| P-13 header order is unchanged. | Arrow row first, then the range, then the relative label. Report 005 says the landscape header still takes about 130 dp. |

Not checked in code: the theme (`DayflowTheme.kt`) and swipe/sheet changes beyond what the reports state. Device behavior is not claimed anywhere below.

## Proposed patch

**docs/DESIGN.md line 5**

Old:
```
**Implementation status:** approved target, not yet implemented or visually verified in the Android app. The existing planner and editor remain the current implementation until a dedicated redesign task passes the acceptance checks below.
```
New:
```
**Implementation status:** implemented in the Android app (planner, editor, category sheet and dialogs), with automated checks passing. Device and visual acceptance, TalkBack, and Retry on a device are recorded in the task audit (`docs/tasks/2026-12-05-android-redesign/`): [DEVICE-RESULT]. Until that evidence is recorded, treat the checks below as pending.
```

**docs/DECISIONS.md D-31, Reason column**

Old: `Approved target; implementation and visual acceptance are pending. |`

New: `Implemented on 2026-12-05 (theme, planner, editor, category sheet); device and visual acceptance: [DEVICE-RESULT]. |`

**docs/DECISIONS.md P-12**

Old:
```
| P-12 | Planner icons are about ten `ImageVector`s in shared code (`PlannerIcons`), built from Google Material Icons path data copied verbatim (Apache License 2.0, filled 24 dp set from Android Studio's bundled assets; the source and version are noted next to each icon). Compose's common path parser reads them, so no icon library is added. | No new dependency. The repository now contains copied Apache-2.0 path data, so the source comment must stay with it. Replacing them with an icon library later only touches that file. This describes the current implementation; D-31 requests outline category icons for the pending redesign. |
```
New:
```
| P-12 | Planner icons are 14 `ImageVector`s in shared code (`PlannerIcons`), built from Google Material Icons path data copied verbatim (Apache License 2.0; the source and version are noted next to each icon). Category icons and Back use the outlined 24 dp set from Android Studio's bundled assets (`work_outline` stands in for `work`, whose outlined asset is a solid briefcase). The Personal Development `eco` leaf is not in that bundle and is copied from google/material-design-icons at commit 10ecc147. Controls (add, check, chevrons, delete, expand, undo) remain the filled set. Compose's common path parser reads them, so no icon library is added. | No new dependency. The repository contains copied Apache-2.0 path data from two sources, so the source comments must stay with it. Replacing them with an icon library later only touches that file. |
```

**docs/IMPLEMENTATION_PLAN.md line 55**

Old:
```
- **Design target pending (D-31).** Implement the [approved Damson/Iris design](DESIGN.md), including the compact Back/title editor header and pinned bottom Cancel/Save row (AC-17). Earlier UI verification does not certify this redesign. Run the affected design acceptance checks on the implemented screens.
```
New:
```
- **Implemented (D-31).** The [Damson/Iris design](DESIGN.md) is in the planner, editor and category sheet: the centered week header, outlined category icons, visible field labels above the editor fields, the compact Back/title header and the pinned bottom Cancel/Save row (AC-17). The list reserves room for a visible snackbar as well as the floating button. Host tests passed (305 at last run). Earlier UI verification does not certify this redesign; device and visual acceptance, TalkBack and Retry on a device: [DEVICE-RESULT].
```

**docs/IMPLEMENTATION_PLAN.md line 56, "Remaining" sentence**

Old tail:
`Known limits for review: in landscape at 200% text the pinned week header leaves about three list rows (P-13), and with the keyboard open the focused title's floating label is slightly clipped under the editor's top bar; the reveal assumes a fixed clearance for the floating button, ignoring a visible snackbar.`

New tail:
`Known limit for review: in landscape at 200% text the pinned week header leaves about three list rows (P-13). Keyboard insets, 3-button navigation, 200% text and 360 dp width on the redesigned editor: [DEVICE-RESULT].`

The clipped floating label and the fixed-clearance snackbar limit are dropped. The floating label no longer exists (T-06), and the snackbar is now counted.

**docs/V1_SPEC.md line 9**

Old: `The redesign is pending implementation.`

New: `The redesign is implemented; device acceptance is recorded in the task audit.`

**README.md line 5, last sentence**

Old: `The approved Damson/Iris redesign and bottom editor actions in [the design guide](docs/DESIGN.md) are not implemented yet.`

New: `The approved Damson/Iris redesign and bottom editor actions in [the design guide](docs/DESIGN.md) are implemented; device and visual acceptance are recorded in the task audit: [DEVICE-RESULT].`

**README.md line 23**

Old: `Approved visual target and design acceptance; redesign implementation is pending`

New: `Approved visual target and design acceptance; redesign implemented, device acceptance in the task audit`

**CLAUDE.md line 7**

Old: `The approved redesign remains pending implementation; the exploratory comparison is not the final layout.`

New: `The approved redesign is implemented (device acceptance is recorded in the task audit); the exploratory comparison is not the final layout.`

CLAUDE.md line 5 still lists only the earlier planner features. I left it alone because it is not stale.

**AGENTS.md line 7:** no change. "A planned redesign is not delivered behavior" is generic guidance, and DESIGN.md's status line now supplies the facts, so AGENTS.md and CLAUDE.md stay consistent.

## Open questions

1. **`[DEVICE-RESULT]` fill-in.** The coordinator should replace it with the evidence once on-device review joins. If acceptance is partial, say so rather than writing "verified". Retry on a device (CR-4) stays outstanding unless the user waives it.
2. **Test count.** I wrote "305 at last run", which is the figure in both implementer reports. The coordinator may drop it or update it if the test writer's new theme, icon and text tests change the total.
3. **T-08 spacing values.** These were accepted pending visual review. I did not document them, because DESIGN.md does not specify them.
4. **Remaining DESIGN.md items not covered here.** These are the keyboard insets, 3-button navigation, 200% text and 360 dp width. I folded them into the Remaining `[DEVICE-RESULT]`. If you want each listed as its own note, say so.
5. **ARCHITECTURE.md line 53** cites P-12 for icons. The reference is still valid, so I did not patch it. I did not check whether ARCHITECTURE.md describes the theme or `DayflowTheme`.

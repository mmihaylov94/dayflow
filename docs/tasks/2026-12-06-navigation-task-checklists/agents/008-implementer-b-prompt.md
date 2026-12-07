Assignment: D008, dayflow-implementer, W-impl-b (Implementer B, view models and UI), new, implement (UI part 1)

Goal and done condition: Implement plan 003 UI part 1. Done when the module compiles and these are in place:
1. Navigation (plan 003 section 4): `PlannerTab {Week, Inbox}`, `tab`, `isProfileMenuOpen`, originating-tab memory for Review/History/Lists, selected week never reset by navigation; Material 3 bottom bar on Weekly and Inbox only (Inbox left, Weekly middle, right item `enabled = false`, no action, named "Unavailable", outlined-circle glyph); profile icon top-left of the Damson header on Weekly and Inbox (outlined `account_circle` path copied as in P-12, named "Profile") opening an anchored dropdown with exactly Lists, Completion history, Review unfinished tasks, Categories (disabled), Profile settings (disabled), no counts, Review always enabled; back stack rules; shortcut chips (`ShortcutRow`, `PlannerShortcut`) removed; no Inbox badge.
2. Header relative label (001-draft section 5, AC-83): "Current week"/"Next week"/"Previous week" under the range, accessible name range → label → return action; arrows and tap-to-return unchanged; range wraps only after the dash.
3. Compact rows (plan 003 section 9 "Compact rows", AC-102): trailing localized short weekday on the title line via an expect/actual `WeekdayNames` (androidMain actual from the device locale), never truncated, title wraps; second line "Overdue"/"Notes"/"Checklist · d/t" (from `Task.checklistProgress`); no weekday without deadline; Inbox and Overdue rows "Mon 7 Dec" (year when different); Due today rows no date; grandfathered mismatch rows "7 Dec" with spoken "outside this week".
4. Show guard and snackbar dismissal (section 10); Lists UI: New list offers List and Checklist only, import message with the three counts (section 10 copy), stale-state messages for import into a deleted list and adding an item to a deleted list.
Part 2 (checklist editor, U-2 dialog, I3/I5 notices, conflict flows and dialogs, bounded pickers) comes in a later resume; do not start it, but keep the editor compiling.

State: branch feat/2026-12-06-navigation-task-checklists; J1/J1b landed (read agents/006-implementer-a-result.md for actual signatures and deviations). Snapshot WRITING.

Decisions (binding): plan 003 (plans/003-final.md; "unchanged" sections live in 002-final/001-draft), U-1..U-4, C-1..C-5 in decisions.md, P-33 defaults are agent defaults. Design: docs/DESIGN.md (Weekly planner, Inbox/Review/History, Lists, Interaction, Adaptation) — I2 Damson header, Iris surfaces, existing row/controls; editor keeps compact Back-and-title header (D-31). No android.* in shared code.

Read: plans/003-final.md sections 3, 4, 9 (rows), 10, 12 (AC-78–83, 102, 104, 105), 13 ("Implementer B"); 001-draft sections 2, 4, 5; DESIGN.md relevant sections; App.kt, planner/*, lists/ui/*.

Parallel peers: Implementer A owns commonMain task/*, data/*, lists/ListModels.kt, lists/ListResults.kt, schemas; the test writer owns all test source sets. Do not edit their files; request changes in your result.

Ownership: App.kt, planner/*, lists/ui/*, theme/*, androidMain planner/* (new WeekdayNames actual), new UI files (BottomBar.kt, ProfileMenu.kt, etc. under planner/).

Checks: compile-level only (`:composeApp:compileAndroidMain`, `:androidApp:compileDebugKotlin` from apps/mobile); serialize Gradle with A (wait and retry if a build is running). No host test runs.

Return: outcome; changed/new files; actual commands/results; the view-model function and state names the test writer needs (J2 for part 1); deviations and requests to other owners; next action. ~400 words plus lists.

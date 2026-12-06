# Clarifications

Asked by the coordinator through AskUserQuestion on 2026-12-06, in two calls (the tool takes at most four questions per call), after plan draft 001 ([agents/001-planner-result.md](agents/001-planner-result.md), section 9). Status: **all answered** (2026-12-06). Question text and options are as sent; option descriptions are abbreviated here only where marked "…".

## Call 1

**Q1 (header "List kinds").** "Lists Q1: What kinds of list should Dayflow offer? (The planner's draft needs this for the schema.)"
- Three fixed kinds (Recommended): "Chosen when the list is created, fixed afterwards: List (check off, schedule as task), Shopping list (trips with shopping wording), Checklist (trips with neutral wording, e.g. packing)."
- Two kinds + wording switch: "List and Checklist; each checklist has a 'use shopping wording' setting."
- One kind, everything: "Every list supports check-off, scheduling and trips, with a wording switch."

**Answer (owner):** Three fixed kinds (Recommended).

**Q2 (header "Usual items").** "Lists Q2: On a reusable checklist like 'Usual groceries', which items start selected when you start a trip?"
- Every item (Recommended): "Everything on the checklist is a usual item and starts selected; you skip what you don't need this time."
- Per-item 'usual' flag: "Occasional items can stay on the list but start unselected. Adds a column and a control per item."

**Answer (owner):** Every item (Recommended).

**Q3 (header "Schedule").** "Lists Q3: How should 'Schedule as task' work for a persistent-list item?"
- Category, then week (Recommended): "Category sheet, then week chooser; the task is created at once with the item's title only. Add a deadline or reminder later in the editor."
- Prefilled task editor: "Category sheet, then the full editor prefilled; Save creates and links the task. Allows deadline, reminder, repeat or Inbox up front, but touches the editor's save path."

**Answer (owner):** Category, then week (Recommended).

**Q5 (header "Import").** "Lists Q5: Which tasks can you pick from when bringing task titles into a list?"
- All tasks, deduplicated (Recommended): "Unfinished and completed tasks (Inbox and all weeks). Identical titles collapse to one; titles already on the list are skipped. Coordinator's pick: past grocery tasks are probably completed. The planner recommended the next option."
- Unfinished only, deduplicated: "Only unfinished tasks; identical titles collapse and titles already on the list are skipped."
- Unfinished only, no dedupe: "Only unfinished tasks; every selected title is added as-is."

**Answer (owner):** All tasks, deduplicated (Recommended). Note: here the coordinator's recommendation differed from the planner's (planner recommended "Unfinished only, deduplicated").

## Call 2

**Q4 (header "Deletion").** "Lists Q4: What happens when one side of a linked list item and task is deleted?"
- Nothing cascades (Recommended): "Task delete dialog stays exactly as today (D-30). A deleted task leaves the item on its list, unlinked, with its last checked state, and 'Schedule as task' is offered again. Item and list delete dialogs say the scheduled task stays in your planner."
- As above + name the list: "Same, but the task delete dialog adds a line naming the list (changes the confirmed D-30 copy)."
- Task delete checks item: "Deleting a linked task also marks the list item checked off."

**Answer (owner):** Nothing cascades (Recommended).

**Q6 (header "Mid-trip edit").** "Lists Q6: Can you edit a reusable checklist while a trip is in progress?"
- Locked until finish (Recommended): "The reusable list can't be edited during a trip; add one-off extras instead. Editing can be allowed later without a schema change."
- Editable, next trip: "Edits are allowed and apply from the next trip; the current trip is unchanged."
- Editable, flows into trip: "Edits are allowed and also appear in the current trip."

**Answer (owner):** Locked until finish (Recommended).

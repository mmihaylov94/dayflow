# Clarifications

Asked 2026-12-06 in one AskUserQuestion batch after plan draft 001 ([plans/001-draft.md](plans/001-draft.md), section 11). Status: answered 2026-12-06. Draft question Q3 (existing v5 deadline/week mismatches) was not asked: the prompt delegates that policy to planning ("During planning, document a data-preserving upgrade policy"), so it is recorded as coordinator decision C-1 in [decisions.md](decisions.md).

## Q1 (draft Q1). Manual done

Question: "Checklist tasks: what should manually completing or reopening one do to its items? This applies to the checkbox, swipe, due overview and a linked List item."

Options:
1. "Tick, then undo (Recommended)": "Completing ticks every outstanding item. Reopening unticks only the items that the complete action ticked, so items you ticked yourself stay ticked. A completed task always shows every item checked."
2. "Tick all, untick all": "Completing ticks every item, and reopening unticks every item, so reopening resets progress."
3. "Leave items alone": "Completing and reopening never touch the items, so a completed task can show 2/3 checked."
4. "Ask, then tick": "Same as the first option, but completing a task with unchecked items first asks: \"2 items unchecked. Complete anyway?\""

Answer (owner): **"Tick, then undo (Recommended)"**.

## Q2 (draft Q2). Mode switch

Question: "In the editor of an existing task, switching between Notes and Checklist: how should the content of the other mode be protected?"

Options:
1. "Confirm on Save (Recommended)": "Both kinds of content stay in the draft while you switch back and forth. Save asks \"Remove the notes?\" or \"Remove the checklist? 2 of 5 checked\" (Keep editing / Remove and save). Only one mode is stored."
2. "Keep both hidden": "Store notes and the checklist together and show only the selected mode; switching back restores the other. Nothing is ever lost, but the hidden content is invisible."
3. "Block switching": "You can't switch until the current mode's content is cleared."

Answer (owner): **"Confirm on Save (Recommended)"**.

## Q3 (draft Q4). Bulk move

Question: "Bulk move in Review: when some of the selected tasks have deadlines outside the destination week, how do you resolve them?"

Options:
1. "One dialog (Recommended)": "A single dialog offers \"Use the same weekday in 7–13 Dec\", \"Clear deadlines\" (only if none of the conflicting tasks repeats) and Cancel. Cancel writes nothing."
2. "Each task in turn": "Resolve each conflicting task with Choose date / Clear / Cancel all. Most precise, but slow when many tasks conflict."
3. "Move the rest": "Move only the tasks without a conflict and leave the conflicting ones selected with a notice."

Answer (owner): **"One dialog (Recommended)"**.

## Q4 (draft Q5). Legacy trip

Question: "Upgrade: what should happen to a shopping or checklist trip that is still in progress from PR #20?"

Options:
1. "Card: continue or discard (Recommended)": "The trip is kept untouched. The checklist shows an \"Unfinished trip from before the update\" card with View, \"Continue in a task\" (an editor prefilled with the selected items, extras and checks) and Discard."
2. "Auto-convert to Inbox": "The upgrade turns the trip into an Inbox task holding that checklist and progress. No action is needed, but your Inbox count changes without you doing anything."
3. "Read-only + discard": "Keep the trip for viewing only, with Discard. You can see it but can't resume it."

Answer (owner, free text via Other): **"The app is not live yet, so there shouldn't be any"**.

Coordinator interpretation (C-2 in decisions.md, not an owner answer): no legacy-trip UI or conversion flow is built. The upgrade stays non-destructive: the v5 trip tables and rows are kept unchanged in v6 (so any trip remains recoverable from the database), the migration test asserts this, and DATA_MODEL documents that retained trip rows are not shown and how they could be converted later.

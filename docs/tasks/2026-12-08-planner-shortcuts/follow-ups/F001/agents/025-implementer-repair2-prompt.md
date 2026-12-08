F001 repair round 2 of 2 (final). Comment-only change. Do not change behaviour.

The reviewer's closure is in follow-ups/F001/agents/023-reviewer-closure-result.md, with dispositions in follow-ups/F001/decisions/001-review-dispositions.md, round 2.

Own only these files:
- apps/mobile/composeApp/src/commonMain/kotlin/app/dayflow/planner/PlannerGestures.kt
- WeekPickerDialog.kt
- WeekChooserSheet.kt

Make two changes:

1. Add the unguarded full-width strip beside the sheet drag handle to the KDoc "Not covered" list, around PlannerGestures.kt:278-279, and to the sheet comments in WeekPickerDialog.kt around lines 107-109 and WeekChooserSheet.kt around lines 66-68.
   - Material3 centres the handle in a fillMaxWidth Box, but only the 32 × 48 dp handle is guarded.
   - A second finger in the strip does not cancel the month or week swipe.
   - Nothing in the strip is tappable.
   - Making the slot full width would widen Material3's tap, tooltip and focus bounds, so it is left for owner review.
2. Soften "consumed before anything else sees it" at about line 284. Material3's drag-handle tooltip wrapper is an ancestor and sees the Initial pass first, so a long-held second finger can still show the "Drag handle" tooltip. That is cosmetic.

Keep the wording short. Then run `./gradlew :composeApp:compileKotlinAndroid -q` or the nearest compile task from apps/mobile, which confirms the edits are comment-only, and report the result. Do not run device tests: the test writer is the only runner. Report the changed lines.

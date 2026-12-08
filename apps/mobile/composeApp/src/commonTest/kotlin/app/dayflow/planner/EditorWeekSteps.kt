package app.dayflow.planner

/**
 * Test steps for the editor's week (slice B2 replaced the inline previous/next arrows with the week picker): each moves
 * the draft's week one week through the real picker path, Change, a picker row, then "Use week". Does nothing when the
 * draft has no week or the picker cannot open (an editor saving or deleting), like the old arrows.
 */
internal fun WeeklyPlannerViewModel.moveEditorToNextWeek() = moveEditorWeek(next = true)

/** See [moveEditorToNextWeek]. */
internal fun WeeklyPlannerViewModel.moveEditorToPreviousWeek() = moveEditorWeek(next = false)

private fun WeeklyPlannerViewModel.moveEditorWeek(next: Boolean) {
    val week = uiState.editor?.fields?.week ?: return
    openEditorWeekPicker()
    if (uiState.weekPicker?.purpose != WeekPickerPurpose.Editor) return
    selectPickerWeek(if (next) week.next() else week.previous())
    confirmWeekPicker()
}

/** The Inbox editor's Schedule through the picker, accepting the week it opens on (the current week). */
internal fun WeeklyPlannerViewModel.scheduleEditorWeekWithPicker() {
    openEditorWeekPicker()
    if (uiState.weekPicker?.purpose != WeekPickerPurpose.Editor) return
    confirmWeekPicker()
}

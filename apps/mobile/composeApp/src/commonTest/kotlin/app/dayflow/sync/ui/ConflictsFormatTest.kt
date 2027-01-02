package app.dayflow.sync.ui

import app.dayflow.planner.PlannerText
import app.dayflow.planner.WeekdayNames
import app.dayflow.sync.conflict.ConflictAction
import app.dayflow.sync.conflict.ConflictDetails
import app.dayflow.sync.conflict.ConflictItem
import app.dayflow.sync.conflict.ConflictKind
import app.dayflow.sync.conflict.ResolveOutcome
import app.dayflow.sync.conflict.RowChange
import app.dayflow.sync.conflict.ShownValue
import app.dayflow.task.TaskDraft
import app.dayflow.testing.EnglishTaskDateFormat
import app.dayflow.testing.EnglishWeekRangeFormat
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime

/** What the pages say about each kind of entry. */
class ConflictsFormatTest {
    private val today = LocalDate(2027, 1, 4)
    private val format = ConflictsFormat(EnglishWeekRangeFormat, EnglishTaskDateFormat, WeekdayNames.English, is24Hour = true, today = today)

    private fun dayText(date: String) = EnglishTaskDateFormat.weekdayDayMonth(LocalDate.parse(date), withYear = false)
    private fun ShownEntry.side(title: String) = sides.single { it.title == title }.details.map { it.label to it.value }
    private val ShownEntry.labels get() = actions.map { it.label }
    private val ShownEntry.filled get() = actions.filter { it.isPrimary }.map { it.label }

    private fun ShownEntry.words(): List<String> = listOfNotNull(heading, type, why, limit, rule, ruleHelp) + labels +
        sides.flatMap { side -> listOf(side.title, side.note) + side.details.flatMap { listOf(it.label, it.value) } }

    @Test
    fun twoVersionsShowWholeValuesWithEqualChoices() {
        val shown = format.entry(ConflictSamples.schedule)
        assertEquals("Water plants", shown.heading)
        assertEquals("Task · Planned day and time", shown.type)
        assertEquals(listOf("Planned day and time" to "${dayText("2027-01-07")} · 10:00"), shown.side("Mine"))
        assertEquals(listOf("Planned day and time" to "${dayText("2027-01-04")} · No time"), shown.side("Other"))
        assertTrue("in use now" in shown.sides[1].note)
        assertEquals(listOf("Keep mine", "Keep other"), shown.labels)
        assertEquals(emptyList(), shown.filled, "neither is preselected")
    }

    @Test
    fun aPlannedDayInAnotherWeekNamesItsWeekAndNoWeekIsTheBacklog() {
        val shown = format.entry(
            ConflictSamples.schedule.copy(
                mine = listOf(row("week_start" to day("2027-01-11"), "due_date" to day("2027-01-12"), "planned_time" to ShownValue.None)),
                other = listOf(row("week_start" to ShownValue.None, "due_date" to ShownValue.None, "planned_time" to ShownValue.None)),
            ),
        )
        assertTrue(shown.side("Mine").single().second.endsWith("${dayText("2027-01-12")} · No time"))
        assertEquals(3, shown.side("Mine").single().second.split(" · ").size)
        assertEquals("${PlannerText.INBOX} · No planned day", shown.side("Other").single().second)
    }

    @Test
    fun aGoalsTargetHasItsUnit() {
        val shown = format.entry(ConflictSamples.goalValue)
        assertEquals("Goal · Type and target", shown.type)
        assertTrue("km" in shown.side("Mine").single().second)
    }

    private fun goalValue(unit: String, mine: Array<Pair<String, ShownValue>>, other: Array<Pair<String, ShownValue>>) = format.entry(
        ConflictSamples.goalValue.copy(unit = unit, mine = listOf(row(*mine, item = ConflictItem.GOAL)), other = listOf(row(*other, item = ConflictItem.GOAL))),
    )

    @Test
    fun theTwoDatesOfAnOutcomeAreOneValue() {
        val shown = goalValue(
            "dates",
            mine = arrayOf("start_date" to day("2027-01-05"), "target_date" to day("2027-03-01")),
            other = arrayOf("start_date" to ShownValue.None, "target_date" to ShownValue.None),
        )
        assertEquals("Goal · Dates", shown.type)
        assertEquals(listOf("Dates" to "Start date: ${dayText("2027-01-05")}\nTarget date: ${dayText("2027-03-01")}"), shown.side("Mine"))
        assertEquals(listOf("Dates" to "Start date: Not set\nTarget date: Not set"), shown.side("Other"))
        assertEquals(emptyList(), shown.filled, "neither is preselected")
    }

    @Test
    fun anOutcomesStatusAndTextsAreNamed() {
        val status = goalValue("status", arrayOf("status" to text("paused")), arrayOf("status" to text("achieved")))
        assertEquals(listOf("Status" to "Paused") to listOf("Status" to "Achieved"), status.side("Mine") to status.side("Other"))
        val unknown = goalValue("status", arrayOf("status" to text("someday_x")), arrayOf("status" to text("active")))
        assertEquals(listOf("Status" to "Can't be shown") to listOf("Status" to "Active"), unknown.side("Mine") to unknown.side("Other"))
        val plan = goalValue("plan", arrayOf("plan" to text("One\n\nTwo")), arrayOf("plan" to ShownValue.None))
        assertEquals(listOf("Plan" to "One\n\nTwo") to listOf("Plan" to "None"), plan.side("Mine") to plan.side("Other"))
        assertEquals("Goal · Description", goalValue("description", arrayOf("description" to text("Why")), arrayOf("description" to ShownValue.None)).type)
    }

    /** It has no target and no current value, so none is shown. What was never set says nothing either. */
    @Test
    fun aDeletedOutcomeShowsWhatItHas() {
        val whole = row(
            "kind" to text("outcome"), "target_hundredths" to ShownValue.Number(0), "unit" to ShownValue.None,
            "name" to text("Find a job"), "current_hundredths" to ShownValue.Number(0), "status" to text("active"),
            "description" to ShownValue.None, "plan" to text("Write to five people"), "start_date" to ShownValue.None, "target_date" to day("2027-03-01"), item = ConflictItem.GOAL,
        )
        val shown = format.entry(ConflictSamples.deleted.copy(item = ConflictItem.GOAL, mine = listOf(whole)))
        assertEquals(
            listOf("Type" to "Outcome", "Target date" to dayText("2027-03-01"), "Plan" to "Write to five people"), shown.side("Your version"),
        )
    }

    @Test
    fun theRulesOfAnOutcomeAreExplained() {
        assertTrue("to or from Outcome" in ConflictsText.rule("G4"))
        assertEquals("The start date can't be after the target date.", ConflictsText.rule("G5"))
    }

    @Test
    fun aChangeThatDoesNotFitShowsTheWholeChangeAndTheRule() {
        val shown = format.entry(ConflictSamples.doesNotFit)
        assertEquals("Task · 2 details", shown.type)
        assertEquals(listOf("Planned time" to "14:00", "Priority" to "High"), shown.side("Your whole change"))
        assertEquals(listOf("Planned time" to "None", "Priority" to "Medium"), shown.side("Now"))
        assertEquals("A planned time needs a planned day.", shown.rule)
        assertEquals(listOf("Keep mine", "Keep other"), shown.labels)
    }

    @Test
    fun aDeletedTaskShowsItsVersionWithSubtasks() {
        val shown = format.entry(ConflictSamples.deleted)
        assertEquals(
            listOf("Category" to "Home", "Planned day" to dayText("2027-01-07"), "Planned time" to "09:30", "Priority" to "High", "Subtasks" to "Back garden\nBalcony"),
            shown.side("Your version").map { (label, value) -> label to value },
        )
        assertEquals(listOf("Discard", "Restore"), shown.labels)
        assertEquals(listOf("Restore"), shown.filled)
        assertEquals(listOf("Discard", "Restore as a one-off task"), format.entry(ConflictSamples.replacedOccurrence).labels)
    }

    @Test
    fun aShortenedEntrySaysWhatRestoreCannotBringBack() {
        val shown = format.entry(ConflictSamples.shortened)
        assertEquals("Some of this was too large to keep. Restore brings back the rest.", shown.limit)
        assertEquals(listOf("Discard", "Restore"), shown.labels)
        assertEquals(shown.limit, format.entry(ConflictSamples.deletedSeries.copy(isShortened = true)).limit)
        assertNull(format.entry(ConflictSamples.deleted).limit)
        val gone = ConflictSamples.shortened.copy(actions = listOf(ConflictAction.DISCARD), isRowMissing = true)
        assertNull(format.entry(gone).limit, "there is no Restore to speak of")
    }

    @Test
    fun aDeletedRepeatListsItsTasks() {
        val shown = format.entry(ConflictSamples.deletedSeries)
        assertEquals("Repeating task · 2 tasks", shown.type)
        assertEquals(listOf("Task 1" to dayText("2027-01-05"), "Task 2" to dayText("2027-01-06")), shown.side("Your version"))
        assertEquals(listOf("Discard", "Restore as one-off tasks"), shown.labels)
    }

    @Test
    fun aChangeOfARepeatShowsWhatWasAskedAndWhatRepeatsNow() {
        val shown = format.entry(ConflictSamples.repeatChange)
        val mine = shown.side("Your change").toMap()
        assertEquals("This and following, from ${dayText("2027-01-07")}", mine["Applies to"])
        assertEquals("18:00", mine["Planned time"])
        assertTrue(mine.getValue("Repeat").contains("Mon") && mine.getValue("Repeat").contains("Thu"), mine.getValue("Repeat"))
        assertEquals(PlannerText.EVERY_DAY, shown.side("Now").toMap()["Repeat"])
        assertEquals(listOf("Discard", "Apply again"), shown.labels)
    }

    @Test
    fun aGroupedCompletionCountsItsSubtasks() {
        val shown = format.entry(ConflictSamples.completion)
        assertEquals(listOf("Completion" to "Completed", "Subtasks" to "2 of 2 checked"), shown.side("Your change"))
        assertEquals(listOf("Completion" to "Not completed", "Subtasks" to "1 of 2 checked"), shown.side("Now"))
    }

    @Test
    fun copiesEndedAndRefusedEntriesHaveTheirOwnChoices() {
        assertEquals(listOf("Delete this copy", "Keep"), format.entry(ConflictSamples.copy).labels)
        assertEquals(listOf("Your copy"), format.entry(ConflictSamples.copy).sides.map { it.title })
        assertEquals(listOf("Discard", "Keep as a one-off task"), format.entry(ConflictSamples.ended).labels)
        assertEquals(listOf("Discard"), format.entry(ConflictSamples.invalid).labels)
        assertEquals(listOf("Title" to "New name"), format.entry(ConflictSamples.invalid).side("Your change"))
    }

    @Test
    fun aTaskAfterTheEndOfItsRepeatNamesTheLastDayWhereItIsKnown() {
        val ended = ConflictSamples.ended
        assertEquals("The repeat was ended on another device before this day. You changed this later one here.", format.entry(ended).why)
        val repeat = row("until_date" to ShownValue.Day(LocalDate.parse("2027-01-04")), item = ConflictItem.SERIES)
        assertEquals(
            "The repeat was ended on another device on ${dayText("2027-01-04")}. You changed this later one here.",
            format.entry(ended.copy(other = listOf(repeat))).why,
        )
    }

    @Test
    fun aChangeThatIsTooLargeSaysItsSizeAndOffersABackup() {
        val shown = format.entry(ConflictSamples.tooLarge)
        assertEquals(listOf("Category" to "Deleted", "Tasks moved to Random" to "30"), shown.side("Your change"))
        assertTrue(shown.offersExport)
        assertEquals(1, (ConflictSamples.conflicts).count { format.entry(it).offersExport })
    }

    @Test
    fun aGoneRowAndAnUnreadableChangeStillHaveAPageThatDiscardCloses() {
        listOf(ConflictSamples.unreadable, ConflictSamples.rowGone).forEach {
            val shown = format.entry(it)
            assertEquals(listOf("Discard"), shown.labels)
            assertTrue(shown.heading.isNotBlank() && "discard" in shown.why)
        }
        assertEquals(emptyList(), format.entry(ConflictSamples.unreadable).sides)
        assertNull(format.entry(ConflictSamples.rowGone).rule)
    }

    @Test
    fun aCategorysColorIsNamedOrShownAsItsCode() {
        fun color(key: String) = row("color" to text(key), item = ConflictItem.CATEGORY)
        val shown = format.entry(ConflictSamples.goalValue.copy(item = ConflictItem.CATEGORY, unit = "color", mine = listOf(color("#FFD400")), other = listOf(color("teal"))))
        assertEquals(listOf("Color" to "Custom #FFD400") to listOf("Color" to "Teal"), shown.side("Mine") to shown.side("Other"))
        val unknown = format.entry(ConflictSamples.goalValue.copy(item = ConflictItem.CATEGORY, unit = "color", mine = listOf(color("ultraviolet")), other = listOf(color("#ffd400"))))
        assertEquals(listOf("Color" to "Saved color") to listOf("Color" to "Saved color"), unknown.side("Mine") to unknown.side("Other"))
    }

    @Test
    fun aValueThisVersionDoesNotKnowIsNotShownByItsStoredName() {
        val shown = format.entry(
            ConflictSamples.doesNotFit.copy(
                mine = listOf(row("priority" to text("urgent_x"), "new_column" to text("raw_y"), "goal_id" to reference(ConflictItem.GOAL, null), change = RowChange.UPDATED)),
            ),
        )
        assertEquals(listOf("Priority" to "Can't be shown", "Goal" to "A deleted goal"), shown.side("Your whole change"))
    }

    @Test
    fun longListsAreCounted() {
        val many = (1..25).map { row("title" to text("Step $it"), item = ConflictItem.SUBTASK, id = "s$it", name = "Step $it") }
        val lines = format.entry(ConflictSamples.deleted.copy(mine = ConflictSamples.deleted.mine.take(1) + many)).side("Your version").last().second.lines()
        assertEquals(21, lines.size)
        assertEquals("and 5 more", lines.last())
    }

    /** Internal words, stored names, codes and IDs. The user's own text in the samples holds none of them. */
    @Test
    fun nothingShownOrSpokenIsAnInternalTerm() {
        val forbidden = Regex("[a-z]+_[a-z]+|\\b(null|sync id|revision|server|payload|invariant|entity|series|occurrence_|outbox|epoch|[TSGC][1-7])\\b|[0-9a-f]{8}-|-entry", RegexOption.IGNORE_CASE)
        val alerts = listOf(ConflictsAlert.ChangedAgain, ConflictsAlert.Busy, ConflictsAlert.RowMissing, ConflictsAlert.Refused("S5"), ConflictsAlert.Refused("X9"), ConflictsAlert.Failed)
        (ConflictSamples.conflicts + ConflictSamples.notices).forEach { details ->
            val words = format.entry(details).words() + ConflictsText.line(details) + ConflictsText.discard(details, 2) +
                alerts.map { ConflictsText.alert(it, details) } + ConflictAction.entries.flatMap { listOfNotNull(ConflictsText.action(it, details), ConflictsText.done(it, details)) }
            words.forEach { assertFalse(forbidden.containsMatchIn(it), "${details.id}: $it") }
        }
        val codes = (1..7).flatMap { listOf("T$it", "S$it", "G$it", "C$it") } + "unknown_rule"
        codes.forEach { assertFalse(forbidden.containsMatchIn(ConflictsText.rule(it)), it) }
        val units = listOf("title", "schedule", "series_content", "reminder_template", "current_hundredths", "status", "description", "dates", "plan", "sort_key", "future_unit")
        units.forEach { unit -> assertFalse(forbidden.containsMatchIn(ConflictsText.unit(unit, ConflictItem.TASK)), unit) }
    }

    @Test
    fun noticesSayWhatHappened() {
        val (changed, reopened, moved) = ConflictSamples.notices.map(ConflictsText::notice)
        assertEquals("“Water plants” was changed on another device, so it wasn't deleted.", changed)
        assertEquals("“Water plants” was reopened on another device, so it isn't completed.", reopened)
        assertEquals("“Water plants” moved to “Work”, because its category was deleted on another device.", moved)
        val renamed = ConflictSamples.notices.single { it.code == "name_taken" }
        assertEquals("Another category is already called “Garden”, so yours is now “Garden (2)”.", ConflictsText.notice(renamed))
        ConflictSamples.notices.forEach { assertTrue(it.actions.size <= 2 && it.actions.last() == ConflictAction.DISMISS) }
    }

    @Test
    fun everyAlertSaysWhatTheUserCanDo() {
        val details: ConflictDetails = ConflictSamples.deleted
        assertTrue("Try again in a moment." in ConflictsText.alert(ConflictsAlert.Busy, details))
        assertTrue("choose Discard" in ConflictsText.alert(ConflictsAlert.RowMissing, details))
        assertTrue("choose Keep other" in ConflictsText.alert(ConflictsAlert.Refused("T1"), ConflictSamples.doesNotFit))
        assertTrue("A planned time needs a planned day." in ConflictsText.alert(ConflictsAlert.Refused("T1"), ConflictSamples.doesNotFit))
        assertTrue("choose Dismiss" in ConflictsText.alert(ConflictsAlert.RowMissing, ConflictSamples.changed))
    }

    @Test
    fun discardSaysWhatHappensAndHowMuchElseGoes() {
        assertEquals("“Water plants” and its subtasks stay deleted.", ConflictsText.discard(ConflictSamples.deleted, 0))
        assertEquals("The 2 tasks stay removed. Later changes to 1 other item are discarded too.", ConflictsText.discard(ConflictSamples.deletedSeries, 1))
    }

    @Test
    fun theProfileRowCountsConflictsAndNoticesApart() {
        assertNull(ConflictsText.summary(ConflictCounts(0, 0)))
        assertEquals("3 changes to decide · 2 notices", ConflictsText.summary(ConflictCounts(3, 2)))
        assertEquals("1 change to decide", ConflictsText.summary(ConflictCounts(1, 0)))
        assertEquals("1 notice", ConflictsText.summary(ConflictCounts(0, 1)))
    }

    @Test
    fun theEditorsHintNamesTheTimeThatWaitsForADay() {
        val editor = ResolveOutcome.OpenEditor("id", ITEM_ID, TaskDraft("Water plants", null, null, null, plannedTime = LocalTime(14, 0)), rule = "T1")
        assertEquals("Choose a planned day, then set the time to 14:00.", format.editorHint(editor))
        assertEquals("Check your change, then save.", format.editorHint(editor.copy(rule = null)))
    }

    @Test
    fun aDetailNeverPrintsItsValue() {
        assertFalse("SECRET" in ShownDetail("Title", "SECRET").toString())
        assertEquals(ConflictKind.entries.toSet(), (ConflictSamples.conflicts + ConflictSamples.notices).mapTo(mutableSetOf()) { it.kind }, "every kind has a sample")
    }
}

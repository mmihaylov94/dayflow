package app.dayflow.backup

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus

/** The validator (M1): hard links, uniqueness and read-path catalog ids, and nothing stricter (AC-BR7, AC-BR8). */
class BackupValidationTest {
    private fun problemOf(snapshot: BackupSnapshot): BackupProblem =
        assertIs<BackupValidation.Invalid>(validateBackup(snapshot)).problem

    private fun assertValid(snapshot: BackupSnapshot) = assertIs<BackupValidation.Valid>(validateBackup(snapshot))

    @Test
    fun aPopulatedSnapshotIsValidWithItsCounts() {
        val counts = assertValid(populatedSnapshot()).counts
        assertEquals(
            BackupCounts(
                tasks = 3, completedTasks = 1, repeatingSeries = 1, subtasks = 1, lists = 2, listItems = 2,
                tasksWithReminders = 1, hasDraft = true, categories = 7, goals = 2,
            ),
            counts,
        )
        assertEquals(2, counts.openTasks)
        assertValid(emptySnapshot)
    }

    @Test
    fun aTaskInAMissingSeriesIsADanglingReference() {
        val snapshot = populatedSnapshot().copy(taskSeries = emptyList(), seriesChecklistItems = emptyList())
        assertEquals(BackupProblem.DanglingReference("tasks", "t2", "taskSeries s1"), problemOf(snapshot))
    }

    @Test
    fun aSubtaskOfAMissingTaskIsADanglingReference() {
        val snapshot = populatedSnapshot().let { it.copy(taskChecklistItems = it.taskChecklistItems + subtask("c9", "t9")) }
        assertEquals(BackupProblem.DanglingReference("taskChecklistItems", "c9", "tasks t9"), problemOf(snapshot))
    }

    @Test
    fun aSeriesSubtaskOfAMissingSeriesIsADanglingReference() {
        val snapshot = populatedSnapshot().copy(seriesChecklistItems = listOf(seriesSubtask("sc9", "s9")))
        assertEquals(BackupProblem.DanglingReference("seriesChecklistItems", "sc9", "taskSeries s9"), problemOf(snapshot))
    }

    @Test
    fun aListItemOfAMissingListIsADanglingReference() {
        val snapshot = populatedSnapshot().copy(listItems = listOf(listItem("li9", "l9")))
        assertEquals(BackupProblem.DanglingReference("listItems", "li9", "lists l9"), problemOf(snapshot))
    }

    @Test
    fun softLinksToMissingRowsAreAccepted() {
        val base = populatedSnapshot()
        val snapshot = base.copy(
            listItems = listOf(listItem("li1", "l1", linkedTaskId = "missing-task")),
            taskChecklistItems = listOf(subtask("c1", "t1").copy(sourceListId = "missing-list", sourceItemId = "x")),
            legacyChecklistTripItems = listOf(TripItemRecord("ti1", "missing-trip", "missing-item", "Bread", 0, true, 9)),
            legacyChecklistTrips = listOf(TripRecord("trip1", "missing-list", "in_progress", 1, 2)),
            editorDraft = base.editorDraft.copy(
                draft = draft(targetTaskId = "missing-task").copy(convertItemId = "gone", convertTaskId = "gone-too"),
            ),
            reminderDelivery = listOf(DeliveredMark("missing-task", "2026-12-08T09:30")),
        )
        assertValid(snapshot)
    }

    @Test
    fun valuesTheReadPathToleratesAreAccepted() {
        val base = populatedSnapshot()
        val snapshot = base.copy(
            tasks = base.tasks.map {
                when (it.id) {
                    "t1" -> it.copy(weekStart = "2026-12-09", occurrenceDate = "not a date") // no series: never read
                    else -> it
                }
            },
            taskSeries = listOf(series("s1", repeatRule = "weekdays", weekdays = "1,3,5").copy(reminderOffsetDays = -6, reminderTime = "07:00")),
            lists = base.lists + list("l3", kind = "shopping"),
            editorDraft = base.editorDraft.copy(
                draft = draft(categoryId = "no-such-category").copy(
                    editorReturn = "nowhere", viewedWeek = "2026-12-10", weekdays = "9,1", reminderAt = "soon",
                    plannedTime = "noon", priority = "urgent",
                ),
            ),
            reminderDelivery = listOf(DeliveredMark("t2", "not a time"), DeliveredMark("gone", "2026-12-08T09:30")),
        )
        assertValid(snapshot)
    }

    private fun assertTaskRejected(edit: (TaskRecord) -> TaskRecord) {
        val base = populatedSnapshot()
        val snapshot = base.copy(tasks = base.tasks.map { if (it.id == "t2") edit(it) else it })
        val problem = assertIs<BackupProblem.InvalidContent>(problemOf(snapshot))
        assertEquals("tasks", problem.section)
    }

    private fun assertSeriesRejected(edit: (SeriesRecord) -> SeriesRecord) {
        val base = populatedSnapshot()
        val snapshot = base.copy(taskSeries = base.taskSeries.map(edit))
        val problem = assertIs<BackupProblem.InvalidContent>(problemOf(snapshot), "$snapshot")
        assertEquals("taskSeries", problem.section)
    }

    @Test
    fun taskValuesTheReadPathThrowsOnAreRejected() {
        assertTaskRejected { it.copy(reminderAt = "2026-12-08T25:99") }
        assertTaskRejected { it.copy(reminderAt = "tomorrow") }
        assertTaskRejected { it.copy(plannedTime = "9.30") }
        assertTaskRejected { it.copy(weekStart = "2026-02-30") }
        assertTaskRejected { it.copy(dueDate = "08/12/2026") }
        assertTaskRejected { it.copy(occurrenceDate = "2026-12-8") } // t2 is in series s1
    }

    @Test
    fun seriesValuesTheReadPathOrGenerationThrowsOnAreRejected() {
        assertSeriesRejected { it.copy(repeatRule = "weekdays", weekdays = "5,1,3") } // unordered
        assertSeriesRejected { it.copy(repeatRule = "weekdays", weekdays = "1,8") }
        assertSeriesRejected { it.copy(repeatRule = "weekdays", weekdays = null) } // rule needs days
        assertSeriesRejected { it.copy(repeatRule = "weekly", weekdays = "1") } // days without the rule
        assertSeriesRejected { it.copy(anchorDate = "someday") }
        assertSeriesRejected { it.copy(startDate = "2026-13-01") }
        assertSeriesRejected { it.copy(generatedThrough = "") }
        assertSeriesRejected { it.copy(untilDate = "never") }
        assertSeriesRejected { it.copy(reminderOffsetDays = 1, reminderTime = null) }
        assertSeriesRejected { it.copy(reminderOffsetDays = null, reminderTime = "09:00") }
        assertSeriesRejected { it.copy(reminderOffsetDays = 9, reminderTime = "09:00") }
        assertSeriesRejected { it.copy(reminderOffsetDays = 0, reminderTime = "9am") }
        assertSeriesRejected { it.copy(plannedTime = "25:00") }
        assertSeriesRejected { it.copy(contentMode = "markdown") }
        assertSeriesRejected { it.copy(priority = "urgent") }
    }

    @Test
    fun blankAndRepeatedIdsAreInvalid() {
        val base = populatedSnapshot()
        assertEquals(
            BackupProblem.InvalidContent("tasks", "id t1 appears twice"),
            problemOf(base.copy(tasks = base.tasks + task("t1"))),
        )
        assertEquals(BackupProblem.InvalidContent("lists", "a blank id"), problemOf(base.copy(lists = base.lists + list(" "))))
        assertIs<BackupProblem.InvalidContent>(
            problemOf(base.copy(editorDraft = base.editorDraft.copy(items = base.editorDraft.items + base.editorDraft.items))),
        )
        assertIs<BackupProblem.InvalidContent>(
            problemOf(base.copy(reminderDelivery = base.reminderDelivery + DeliveredMark("t2", "2026-12-09T09:00"))),
        )
    }

    @Test
    fun theDatabasesUniquenessRulesAreChecked() {
        val base = populatedSnapshot()
        assertEquals(
            BackupProblem.InvalidContent("tasks", "series s1 has two tasks on 2026-12-08"),
            problemOf(base.copy(tasks = base.tasks + task("t9", seriesId = "s1", occurrenceDate = "2026-12-08"))),
        )
        assertEquals(
            BackupProblem.InvalidContent("listItems", "two items are linked to task t3"),
            problemOf(base.copy(listItems = base.listItems + listItem("li9", "l1", linkedTaskId = "t3"))),
        )
        assertEquals(
            BackupProblem.InvalidContent("legacyChecklistTrips", "list l2 has two trips"),
            problemOf(base.copy(legacyChecklistTrips = base.legacyChecklistTrips + TripRecord("trip2", "l2", "x", 1, 2))),
        )
        assertIs<BackupProblem.InvalidContent>(
            problemOf(base.copy(editorDraft = base.editorDraft.copy(draft = draft().copy(id = 2)))),
        )
        assertIs<BackupProblem.InvalidContent>(
            problemOf(base.copy(tasks = base.tasks + task("t9", seriesId = "s1", occurrenceDate = null))),
        )
    }

    @Test
    fun catalogIdsTheReadPathCannotReadAreInvalid() {
        val base = populatedSnapshot()
        listOf(
            task("t9", contentMode = "markdown"),
            task("t9", priority = "urgent"),
        ).forEach { bad ->
            assertIs<BackupProblem.InvalidContent>(problemOf(base.copy(tasks = base.tasks + bad)), bad.toString())
        }
        assertIs<BackupProblem.InvalidContent>(problemOf(base.copy(taskSeries = listOf(series("s1", repeatRule = "hourly")))))
        assertIs<BackupProblem.InvalidContent>(problemOf(base.copy(lists = base.lists + list("l9", kind = "pantry"))))
    }

    @Test
    fun aDraftlessSnapshotHasNoDraft() {
        val snapshot = populatedSnapshot().copy(editorDraft = EditorDraftSection(null, emptyList(), emptyList()))
        assertEquals(false, assertValid(snapshot).counts.hasDraft)
    }

    // v2 (D-149, owner answer Q1): hard references are checked against the file's own catalog and goals.

    @Test
    fun aTaskOrSeriesInAMissingCategoryIsADanglingReference() {
        val base = populatedSnapshot()
        assertEquals(
            BackupProblem.DanglingReference("tasks", "t9", "categories gone"),
            problemOf(base.copy(tasks = base.tasks + task("t9", categoryId = "gone"))),
        )
        assertEquals(
            BackupProblem.DanglingReference("taskSeries", "s1", "categories gone"),
            problemOf(base.copy(taskSeries = listOf(base.taskSeries.single().copy(categoryId = "gone")))),
        )
    }

    @Test
    fun aCollapsedUnknownCategoryOrATaskWithAMissingGoalIsADanglingReference() {
        val base = populatedSnapshot()
        assertEquals(
            BackupProblem.DanglingReference("collapsedCategories", "gone", "categories gone"),
            problemOf(base.copy(collapsedCategories = listOf(CollapsedCategoryRecord("gone")))),
        )
        assertEquals(
            BackupProblem.DanglingReference("tasks", "t9", "goals g9"),
            problemOf(base.copy(tasks = base.tasks + task("t9", goalId = "g9"))),
        )
    }

    @Test
    fun softDraftReferencesRestoreUnchanged() {
        val base = populatedSnapshot()
        val draft = draft(categoryId = "gone", targetTaskId = "gone", goalId = "gone").copy(
            initialCategoryId = "gone", listId = "gone", convertItemId = "gone", convertTaskId = "gone",
        )
        assertValid(base.copy(editorDraft = base.editorDraft.copy(draft = draft)))
    }

    @Test
    fun duplicateCategoryNamesIgnoringCaseAreRejectedIncludingCyrillic() {
        val base = populatedSnapshot()
        val duplicate = CategoryRecord("user-2", "РАБОТА", "label", 7, 1_000, 1_000)
        val problem = assertIs<BackupProblem.InvalidContent>(problemOf(base.copy(categories = base.categories + duplicate)))
        assertEquals("categories", problem.section)
    }

    @Test
    fun theCatalogNeedsACategoryWithAName() {
        val base = populatedSnapshot()
        val noCatalog = base.copy(
            categories = emptyList(), tasks = emptyList(), taskSeries = emptyList(), taskChecklistItems = emptyList(),
            seriesChecklistItems = emptyList(), collapsedCategories = emptyList(),
        )
        assertEquals("categories", assertIs<BackupProblem.InvalidContent>(problemOf(noCatalog)).section)
        val blank = base.copy(categories = base.categories + CategoryRecord("blank", "  ", "label", 7, 1, 1))
        assertEquals("categories", assertIs<BackupProblem.InvalidContent>(problemOf(blank)).section)
        // An unknown icon key reads as the default icon: kept.
        assertValid(base.copy(categories = base.categories + CategoryRecord("odd", "Odd", "sparkles", 7, 1, 1)))
        // Q1, AC3.10: a color key that is not one of the eight renders as Plum: kept too, as is any of the eight.
        assertValid(base.copy(categories = base.categories + CategoryRecord("tint", "Tint", "label", 7, 1, 1, color = "PLUM")))
        assertValid(base.copy(categories = base.categories + CategoryRecord("empty", "Empty", "label", 7, 1, 1, color = "")))
        assertValid(base.copy(categories = base.categories.map { it.copy(color = "violet") }))
    }

    @Test
    fun onlyTheBackedUpPreferenceKeysWithBooleanValuesAreAccepted() {
        val base = populatedSnapshot()
        listOf(
            AppPreferenceRecord("backup.pending_restore", "123"),
            AppPreferenceRecord("theme", "dark"),
        ).forEach { pref ->
            val problem = problemOf(base.copy(appPreferences = listOf(pref)))
            assertEquals("appPreferences", assertIs<BackupProblem.InvalidContent>(problem).section, pref.toString())
        }
        val notBoolean = problemOf(base.copy(appPreferences = listOf(AppPreferenceRecord("show_completed", "no"))))
        assertEquals("appPreferences", assertIs<BackupProblem.InvalidContent>(notBoolean).section)
        assertValid(base.copy(appPreferences = emptyList()))
    }

    @Test
    fun goalsMustHaveAKnownKindANameAndAmountsInRange() {
        val base = populatedSnapshot()
        listOf(
            goal("g9", kind = "streak"),
            goal("g9").copy(name = " "),
            goal("g9", target = 0),
            goal("g9", kind = "numeric", target = 100_000_000_000),
            goal("g9", target = 250), // linked tasks: whole tasks only
            goal("g9", current = -1),
            goal("g9", kind = "numeric", unit = " "),
        ).forEach { bad ->
            val problem = problemOf(base.copy(goals = base.goals + bad))
            assertEquals("goals", assertIs<BackupProblem.InvalidContent>(problem).section, bad.toString())
        }
        // A goal switched to linked tasks keeps its old numeric current value and unit.
        assertValid(base.copy(goals = base.goals + goal("g9", current = 1_250, unit = "km")))
        assertValid(base.copy(goals = base.goals + goal("g9", kind = "numeric", target = 99_999_999_999, current = 1)))
    }

    /** An outcome has no amounts, a known status and dates that fit; no other kind has any of its details. */
    @Test
    fun anOutcomeMustHaveWhatOnlyAnOutcomeHas() {
        val base = populatedSnapshot()
        val outcome = goal("g9", kind = "outcome", target = 0)
        for ((start, target) in listOf(null to null, "2027-01-04" to null, null to "2027-01-04", "2027-01-04" to "2027-01-04", "2027-01-04" to "2027-01-05")) {
            assertValid(base.copy(goals = base.goals + outcome.copy(startDate = start, targetDate = target)))
        }
        for (status in listOf("active", "paused", "achieved")) assertValid(base.copy(goals = base.goals + outcome.copy(status = status)))
        // Like a task's notes, a text is kept as it is.
        assertValid(base.copy(goals = base.goals + outcome.copy(description = " ", plan = "x".repeat(10_001))))
        listOf(
            outcome.copy(targetHundredths = 100),
            outcome.copy(unit = "km"),
            outcome.copy(currentHundredths = -1),
            outcome.copy(status = "late"),
            outcome.copy(startDate = "2027-01-05", targetDate = "2027-01-04"),
            outcome.copy(startDate = "2027-02-30"),
            outcome.copy(targetDate = "soon"),
            goal("g9").copy(status = "paused"),
            goal("g9").copy(description = "Text"),
            goal("g9", kind = "numeric").copy(plan = "Text"),
            goal("g9", kind = "numeric").copy(startDate = "2027-01-04"),
            goal("g9").copy(targetDate = "2027-01-04"),
        ).forEach { bad ->
            val problem = problemOf(base.copy(goals = base.goals + bad))
            assertEquals("goals", assertIs<BackupProblem.InvalidContent>(problem).section, bad.toString())
        }
    }

    @Test
    fun draftItemsNeedADraftRow() {
        val base = populatedSnapshot()
        val problem = problemOf(base.copy(editorDraft = base.editorDraft.copy(draft = null)))
        assertEquals("editorDraft", assertIs<BackupProblem.InvalidContent>(problem).section)
    }

    @Test
    fun repeatedNewSectionIdsAreInvalid() {
        val base = populatedSnapshot()
        listOf(
            base.copy(categories = base.categories + base.categories.first().copy(name = "Other")),
            base.copy(collapsedCategories = base.collapsedCategories + base.collapsedCategories),
            base.copy(appPreferences = base.appPreferences + base.appPreferences),
            base.copy(goals = base.goals + base.goals.first()),
        ).forEach { assertIs<BackupProblem.InvalidContent>(problemOf(it)) }
    }

    // Counted repeat ends (F001-3)

    private fun counted(id: String, rule: String, weekdays: String?, count: Int, until: String?) =
        series(id, rule, weekdays).copy(endCount = count, untilDate = until)

    private fun countProblem(vararg series: SeriesRecord): String {
        val base = populatedSnapshot()
        val problem = assertIs<BackupProblem.InvalidContent>(problemOf(base.copy(taskSeries = base.taskSeries + series)))
        assertEquals("taskSeries", problem.section)
        return problem.detail
    }

    @Test
    fun countsOneAnd999AreValidOnEverySchedule() {
        val anchor = LocalDate.parse("2026-12-07") // a Monday
        fun plus(days: Int) = anchor.plus(days, DateTimeUnit.DAY).toString()
        val valid = listOf(
            counted("w1", "weekly", null, 1, plus(0)),
            counted("w999", "weekly", null, 999, plus(998 * 7)),
            counted("d1", "daily", null, 1, plus(0)),
            counted("d999", "daily", null, 999, plus(998)),
            counted("c1", "weekdays", "1,3,5", 1, plus(0)),
            // Three slots a week: 332 whole weeks, then Monday -> Wednesday -> Friday.
            counted("c999", "weekdays", "1,3,5", 999, plus(332 * 7 + 4)),
        )
        val base = populatedSnapshot()
        assertValid(base.copy(taskSeries = base.taskSeries + valid))
    }

    @Test
    fun aSplitSeriesIsValid() {
        // The cut-back piece reads as a date end (count cleared); the later piece carries its own count from its anchor.
        val earlier = series("p1").copy(chainId = "chain", endCount = null, untilDate = "2026-12-14")
        val later = series("p2").copy(
            chainId = "chain", anchorDate = "2026-12-21", startDate = "2026-12-21", endCount = 3, untilDate = "2027-01-04",
        )
        val base = populatedSnapshot()
        assertValid(base.copy(taskSeries = base.taskSeries + earlier + later))
    }

    @Test
    fun countsOutside1To999AreRejected() {
        listOf(0, -1, 1000).forEach { count ->
            val detail = countProblem(counted("x", "weekly", null, count, "2026-12-28"))
            assertTrue(detail.contains("repeat count $count outside 1..999"), detail)
        }
    }

    @Test
    fun aCountWhoseUntilIsNotItsNthDateIsRejected() {
        val detail = countProblem(counted("x", "weekly", null, 4, "2026-12-31"))
        assertTrue(detail.contains("ends on 2026-12-28, but its until date is 2026-12-31"), detail)
    }

    @Test
    fun aCountOffTheSchedulesGridIsRejected() {
        // Tuesdays and Thursdays from a Monday anchor: the count has no first date to count from.
        listOf<String?>(null, "2026-12-10").forEach { until ->
            val detail = countProblem(counted("x", "weekdays", "2,4", 3, until))
            assertTrue(detail.contains("is not on its schedule"), detail)
        }
    }

    @Test
    fun aCountWithoutAnUntilIsRecoveredOnDecode() {
        val base = populatedSnapshot()
        val stored = base.copy(taskSeries = listOf(base.taskSeries.single().copy(untilDate = null)))
        val decoded = assertIs<BackupDecodeResult.Decoded>(BackupCodec.decode(BackupCodec.encode(stored, testMetadata, FakeDigest), FakeDigest))
        assertEquals("2027-01-04", decoded.snapshot.taskSeries.single().untilDate, "the 5th weekly date from 2026-12-07")
        assertEquals(base.taskSeries, decoded.snapshot.taskSeries)
    }
}

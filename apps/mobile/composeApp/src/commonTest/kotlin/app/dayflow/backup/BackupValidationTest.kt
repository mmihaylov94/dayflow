package app.dayflow.backup

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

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
}

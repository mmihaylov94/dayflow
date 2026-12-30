package app.dayflow.backup.ui

import app.dayflow.backup.BackupCounts
import app.dayflow.backup.BackupProblem
import app.dayflow.backup.ExportFailure
import app.dayflow.backup.RestoreIntoAccount
import app.dayflow.planner.PlannerText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The backup copy as designed in the prototype (AC-BR14 and the problem messages). */
class BackupTextTest {

    @Test
    fun theSensitivityCopySaysTheFileIsNotEncryptedAndPermissionsAreNotIncluded() {
        assertTrue("not encrypted" in BackupText.PRIVACY_BODY)
        assertTrue("Save it somewhere private" in BackupText.PRIVACY_BODY)
        assertEquals("Notification and alarm permissions aren't included.", BackupText.PERMISSIONS_NOT_INCLUDED)
        assertTrue("doesn't merge" in BackupText.REPLACES_BODY)
    }

    @Test
    fun eachProblemHasItsMessageAndDamagedFilesShareOne() {
        assertEquals("The file is incomplete. It may not have finished copying.", BackupText.problem(BackupProblem.Truncated))
        assertEquals(BackupText.problem(BackupProblem.Corrupt), BackupText.problem(BackupProblem.IntegrityMismatch))
        assertEquals(
            "Made by a newer version of Dayflow. Update the app to restore it.",
            BackupText.problem(BackupProblem.UnsupportedVersion(found = 2, newer = true)),
        )
        assertNotEquals(
            BackupText.problem(BackupProblem.UnsupportedVersion(2, newer = true)),
            BackupText.problem(BackupProblem.UnsupportedVersion(0, newer = false)),
        )
        val messages = listOf(
            BackupProblem.ReadFailed, BackupProblem.TooLarge, BackupProblem.NotABackup, BackupProblem.Truncated,
            BackupProblem.Corrupt, BackupProblem.UnsupportedVersion(2, true), BackupProblem.UnsupportedVersion(0, false),
            BackupProblem.InvalidContent("tasks", "x"), BackupProblem.DanglingReference("tasks", "t1", "taskSeries s1"),
            RestoreIntoAccount,
        ).map(BackupText::problem)
        assertEquals(messages.size, messages.toSet().size, "every other problem reads differently")
    }

    @Test
    fun aRestoreIntoAnAccountIsExplainedWithoutADetailLine() {
        assertEquals(
            "This device's data belongs to your account, so a backup can't replace it here. You can still export a backup.",
            BackupText.problem(RestoreIntoAccount),
        )
        assertNull(BackupText.problemDetail(RestoreIntoAccount))
    }

    @Test
    fun aTooLargeExportHasItsOwnMessageAndOtherFailuresKeepTheLocationAdvice() {
        assertEquals(
            "This backup is too large to restore later, so it wasn't saved.",
            BackupText.exportFailedBody(ExportFailure.TooLarge),
        )
        assertEquals(BackupText.EXPORT_FAILED_BODY, BackupText.exportFailedBody(ExportFailure.WriteFailed))
        assertEquals(BackupText.EXPORT_FAILED_BODY, BackupText.exportFailedBody(ExportFailure.ReadFailed))
    }

    @Test
    fun anExportThatWasStoppedSaysWhatMayBeInTheFile() {
        assertEquals(
            "It took too long. The file you chose may be incomplete. Choose another place and try again.",
            BackupText.exportFailedBody(ExportFailure.TimedOut),
        )
        assertEquals("The file you chose may be incomplete.", BackupText.exportFailedBody(ExportFailure.Cancelled))
    }

    @Test
    fun anUnrestorableExportSaysNothingWasSavedWithItsDetailWhenThereIsOne() {
        assertEquals(
            "Dayflow found data it can't back up safely (Details: tasks: unknown repeat). Nothing was saved.",
            BackupText.exportFailedBody(ExportFailure.Unrestorable(BackupProblem.InvalidContent("tasks", "unknown repeat"))),
        )
        assertEquals(
            "Dayflow found data it can't back up safely. Nothing was saved.",
            BackupText.exportFailedBody(ExportFailure.Unrestorable(BackupProblem.Corrupt)),
        )
    }

    @Test
    fun onlyContentAndLinkProblemsHaveADetailLine() {
        assertNull(BackupText.problemDetail(BackupProblem.Truncated))
        assertEquals("Details: tasks: unknown repeat", BackupText.problemDetail(BackupProblem.InvalidContent("tasks", "unknown repeat")))
        assertEquals(
            "Details: tasks t1 refers to taskSeries s1, which isn't in the file",
            BackupText.problemDetail(BackupProblem.DanglingReference("tasks", "t1", "taskSeries s1")),
        )
    }

    @Test
    fun theExportCountsLeaveOutZerosAndPluralise() {
        val counts = BackupCounts(
            tasks = 7, completedTasks = 1, repeatingSeries = 0, subtasks = 3, lists = 1, listItems = 0,
            tasksWithReminders = 0, hasDraft = false, categories = 7, goals = 0,
        )
        // Categories always show (the six defaults exist on every device); goals only when there are any.
        assertEquals("7 tasks · 3 subtasks · 1 list · 7 categories", BackupText.exportCounts(counts))
        assertEquals(
            "7 tasks · 3 subtasks · 1 list · 1 category · 2 goals",
            BackupText.exportCounts(counts.copy(categories = 1, goals = 2)),
        )
        assertEquals("6 open · 1 completed", BackupText.taskCount(counts))
        assertEquals("7 open", BackupText.taskCount(counts.copy(completedTasks = 0)))
        assertEquals("1 completed", BackupText.taskCount(counts.copy(tasks = 1, completedTasks = 1)))
        assertEquals("0", BackupText.taskCount(counts.copy(tasks = 0, completedTasks = 0)))
    }

    @Test
    fun theConfirmationNamesWhatIsOnTheDeviceNow() {
        val device = BackupCounts(
            tasks = 1, completedTasks = 0, repeatingSeries = 0, subtasks = 0, lists = 2, listItems = 0,
            tasksWithReminders = 0, hasDraft = false, categories = 6, goals = 1,
        )
        assertEquals(
            "All Dayflow data on this device (1 task, 2 lists, 6 categories and 1 goal) will be replaced by the backup from " +
                "6 Dec 2026. This can't be undone.",
            BackupText.confirmBody(device, "6 Dec 2026"),
        )
    }

    @Test
    fun aFormat1FileRestoresDefaultDisplaySettings() {
        assertEquals("Defaults", BackupText.displaySettings(1))
        assertEquals("Included", BackupText.displaySettings(2))
    }

    @Test
    fun theNotificationLinesReuseTheEditorsWording() {
        assertEquals(PlannerText.NOTIFICATIONS_OFF, BackupText.NOTIFICATIONS_OFF)
        assertEquals(PlannerText.REMINDERS_MAY_BE_LATE, BackupText.REMINDERS_MAY_BE_LATE)
        assertEquals("Backup and restore", PlannerText.MENU_BACKUP)
        assertEquals(BackupText.TITLE, PlannerText.MENU_BACKUP)
    }
}

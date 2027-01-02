package app.dayflow.live

import app.dayflow.backup.BackupFileHandle
import app.dayflow.backup.RestoreOutcome
import app.dayflow.backup.RestoreState
import app.dayflow.goals.GoalStatus
import app.dayflow.sync.SyncTrigger
import app.dayflow.sync.conflict.ConflictAction
import app.dayflow.sync.restore.ConfirmRestoreOutcome
import app.dayflow.sync.restore.PrepareOutcome
import app.dayflow.task.CategoryColor
import app.dayflow.task.CategoryIcon
import app.dayflow.task.CategoryId
import app.dayflow.task.CategoryPaint
import app.dayflow.task.CategoryWriteResult
import app.dayflow.task.paint
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.uuid.Uuid
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

private val FILE = BackupFileHandle("backup")

/** Category colors and icons (3.1.0) on two devices, and through a backup that replaces the account. */
@RunWith(RobolectricTestRunner::class)
class ColorLiveTest : LiveTest() {
    private val id = CategoryId(Uuid.random().toString())
    private val name = "Garden ${id.value.take(8)}"

    private suspend fun LiveDevice.createCategory(icon: CategoryIcon, color: CategoryPaint) {
        tick()
        assertIs<CategoryWriteResult.Saved>(categories.createCategory(this@ColorLiveTest.id, this@ColorLiveTest.name, icon, color))
    }

    private suspend fun LiveDevice.save(name: String = this@ColorLiveTest.name, icon: CategoryIcon? = null, color: CategoryPaint? = null) {
        tick()
        assertIs<CategoryWriteResult.Saved>(categories.updateCategory(this@ColorLiveTest.id, name, icon, color))
    }

    private suspend fun LiveScene.assertCategory(name: String, icon: CategoryIcon, color: String) = listOf(a, b).forEach { device ->
        val shown = assertNotNull(device.categories.getCategory(this@ColorLiveTest.id), device.name)
        assertEquals(Triple(name, icon.key, color), Triple(shown.name, shown.iconKey, shown.colorKey), device.name)
        assertEquals(icon to color, shown.knownIcon to shown.paint.key, "${device.name} shows what is stored")
    }

    @Test
    fun aCustomColorAndAnIconArriveExactly() = live("user8") {
        a.createCategory(CategoryIcon.HOME, CategoryPaint.Custom(0x0A0B0C))
        converge()
        assertCategory(name, CategoryIcon.HOME, "#0A0B0C")
        for ((device, code) in listOf(b to 0xFFD400, a to 0x000000, b to 0xFFFFFF)) {
            val paint = CategoryPaint.Custom(code)
            device.save(color = paint)
            converge()
            assertCategory(name, CategoryIcon.HOME, paint.key)
        }
        // Every icon of the picker, one device after the other.
        CategoryIcon.entries.filter { it != CategoryIcon.HOME }.chunked(2).forEach { icons ->
            a.save(icon = icons.first())
            a.sync()
            b.sync()
            b.save(icon = icons.last().takeIf { it != icons.first() } ?: CategoryIcon.HOME)
            b.sync()
            a.sync()
            assertCategory(name, icons.last().takeIf { it != icons.first() } ?: CategoryIcon.HOME, "#FFFFFF")
        }
        a.save(icon = CategoryIcon.LIGHTBULB, color = CategoryColor.TEAL.paint)
        converge()
        assertCategory(name, CategoryIcon.LIGHTBULB, CategoryColor.TEAL.key)

        // Name, icon and color are fields of their own; two colors are a question.
        a.save(name = "$name, renamed", color = CategoryPaint.Custom(0x3A7BD5))
        b.save(icon = CategoryIcon.EVENT)
        converge()
        assertNoEntries()
        assertCategory("$name, renamed", CategoryIcon.EVENT, "#3A7BD5")
        for ((action, color) in listOf(ConflictAction.KEEP_MINE to "#222222", ConflictAction.KEEP_OTHER to "#333333")) {
            a.save(name = "$name, renamed", color = CategoryPaint.Custom(if (action == ConflictAction.KEEP_MINE) 0x111111 else 0x333333))
            b.save(name = "$name, renamed", color = CategoryPaint.Custom(if (action == ConflictAction.KEEP_MINE) 0x222222 else 0x444444))
            converge()
            b.assertAsked(id.value, "color")
            b.choose(action)
            converge()
            assertCategory("$name, renamed", CategoryIcon.EVENT, color)
            assertNoEntries()
        }
    }

    /** The backup has what was there. Everything of 3.1.0 is changed or deleted before it replaces the account. */
    @Test
    fun aBackupBringsColorsIconsAndOutcomesBack() = live("user8") {
        a.createCategory(CategoryIcon.LIGHTBULB, CategoryPaint.Custom(0xFFD400))
        val goal = a.createGoal(outcome(name).copy(plan = longPlan('P'), targetDate = null))
        a.setStatus(goal, GoalStatus.PAUSED)
        val task = a.create(draft("Water the herbs").copy(categoryId = id, goalId = goal))
        converge()
        val rows = a.rows()
        val backup = a.export()
        assertTrue("#FFD400" in backup.decodeToString(), "the file holds the color as it is stored")

        a.save(icon = CategoryIcon.EVENT, color = CategoryColor.PLUM.paint)
        b.deleteGoal(goal)
        converge()
        assertNull(a.task(task).goalId)

        a.documents.files[FILE.value] = backup
        val ready = assertIs<PrepareOutcome.Ready>(a.restores.prepare(FILE))
        assertEquals(ConfirmRestoreOutcome.STARTED, a.restores.confirm(ready.id))
        a.sync(SyncTrigger.MANUAL)
        assertNull(a.journal())
        assertIs<RestoreOutcome.AccountRestored>(assertIs<RestoreState.Finished>(a.restoring.state.value, "${a.failures}").outcome)
        b.clock.advanceBy(10.minutes)
        b.sync(SyncTrigger.MANUAL)
        converge()

        assertCategory(name, CategoryIcon.LIGHTBULB, "#FFD400")
        assertGoal(goal, outcome(name).copy(plan = longPlan('P'), targetDate = null, status = GoalStatus.PAUSED))
        assertProgress(goal, setOf(task), completed = 0, percent = 0)
        listOf(a, b).forEach { assertEquals(rows, it.rows(), "${it.name} has exactly what the backup had") }
        assertNoEntries()

        // The same file on a device without an account.
        val alone = device("E")
        alone.restore(backup)
        assertEquals(rows, alone.rows())
    }
}

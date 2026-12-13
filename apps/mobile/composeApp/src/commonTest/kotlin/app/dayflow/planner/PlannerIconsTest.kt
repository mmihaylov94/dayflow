package app.dayflow.planner

import app.dayflow.testing.TestCategories
import androidx.compose.ui.graphics.vector.VectorPath
import androidx.compose.ui.unit.dp
import app.dayflow.task.Category
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PlannerIconsTest {

    @Test
    fun everyCategoryHasItsOwnIcon() {
        val icons = TestCategories.all.map { PlannerIcons.forCategory(it.icon) }

        assertEquals(6, icons.size)
        assertEquals(icons.size, icons.map { it.name }.toSet().size, "icon names must be distinct")
        val shapes = icons.map { icon -> icon.root.filterIsInstance<VectorPath>().map { it.pathData } }
        assertEquals(icons.size, shapes.toSet().size, "icon shapes must be distinct")
    }

    @Test
    fun categoryIconsAre24DpWithContent() {
        TestCategories.all.forEach {
            val icon = PlannerIcons.forCategory(it.icon)
            assertEquals(24.dp, icon.defaultWidth, "$it width")
            assertEquals(24.dp, icon.defaultHeight, "$it height")
            assertTrue(icon.root.iterator().hasNext(), "$it has no paths")
        }
    }

    @Test
    fun backArrowMirrorsInRightToLeftLayouts() {
        assertTrue(PlannerIcons.ArrowBack.autoMirror, "ArrowBack must auto-mirror in RTL")
        assertTrue(PlannerIcons.LogOut.autoMirror, "LogOut must auto-mirror in RTL")
    }

    @Test
    fun controlIconsAre24Dp() {
        listOf(
            PlannerIcons.Add,
            PlannerIcons.Check,
            PlannerIcons.ChevronLeft,
            PlannerIcons.ChevronRight,
            PlannerIcons.Delete,
            PlannerIcons.ExpandMore,
            PlannerIcons.Reopen,
            PlannerIcons.ArrowBack,
            PlannerIcons.Profile,
            PlannerIcons.Person,
            PlannerIcons.Lists,
            PlannerIcons.History,
            PlannerIcons.Review,
            PlannerIcons.Categories,
            PlannerIcons.Settings,
            PlannerIcons.LogOut,
            PlannerIcons.ContentCopy,
            PlannerIcons.NorthEast,
            PlannerIcons.DragIndicator,
        ).forEach {
            assertEquals(24.dp, it.defaultWidth, "${it.name} width")
            assertEquals(24.dp, it.defaultHeight, "${it.name} height")
        }
    }
}

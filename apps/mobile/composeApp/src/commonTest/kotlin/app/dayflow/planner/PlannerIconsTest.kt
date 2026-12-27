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
            PlannerIcons.PriorityHigh,
            PlannerIcons.PriorityLow,
            PlannerIcons.ErrorOutline,
            PlannerIcons.InfoOutline,
        ).forEach {
            assertEquals(24.dp, it.defaultWidth, "${it.name} width")
            assertEquals(24.dp, it.defaultHeight, "${it.name} height")
        }
    }

    /** AC2.1, AC2.2 (post-v2 smoke fixes): the two priority glyphs are the prototype's shapes and differ from each other. */
    @Test
    fun priorityGlyphsAreThePrototypeShapes() {
        fun shape(icon: androidx.compose.ui.graphics.vector.ImageVector) =
            icon.root.filterIsInstance<VectorPath>().map { it.pathData }
        assertEquals(
            androidx.compose.ui.graphics.vector.addPathNodes(
                "M12,5.99L19.53,19H4.47L12,5.99M12,2L1,21h22L12,2zM13,16h-2v2h2v-2zM13,10h-2v4h2v-4z",
            ),
            shape(PlannerIcons.PriorityHigh).single(),
        )
        assertEquals(
            androidx.compose.ui.graphics.vector.addPathNodes(
                "M18,6.41L16.59,5L12,9.58L7.41,5L6,6.41l6,6L18,6.41zM18,13l-1.41,-1.41L12,16.17l-4.59,-4.58L6,13l6,6L18,13z",
            ),
            shape(PlannerIcons.PriorityLow).single(),
        )
        assertTrue(shape(PlannerIcons.PriorityHigh) != shape(PlannerIcons.PriorityLow))
    }
}

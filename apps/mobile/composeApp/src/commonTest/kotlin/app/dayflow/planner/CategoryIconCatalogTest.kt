package app.dayflow.planner

import androidx.compose.ui.graphics.vector.VectorPath
import androidx.compose.ui.unit.dp
import app.dayflow.task.CategoryIcon
import app.dayflow.task.CategoryIconGroup
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The 96 category icons (V2.1, D-189): every icon has a 24 dp vector with path data, a unique spoken name and a group;
 * the groups come in picker order with the planned sizes, and both editor grids share one column rule (D-187).
 */
class CategoryIconCatalogTest {

    @Test
    fun everyIconHasADistinctTwentyFourDpVectorWithPathData() {
        val vectors = CategoryIcon.entries.map { icon ->
            val vector = PlannerIcons.forCategory(icon)
            assertEquals(24.dp to 24.dp, vector.defaultWidth to vector.defaultHeight, icon.key)
            assertEquals(24f to 24f, vector.viewportWidth to vector.viewportHeight, icon.key)
            val paths = (0 until vector.root.size).map { vector.root[it] }.filterIsInstance<VectorPath>()
            assertTrue(paths.isNotEmpty() && paths.all { it.pathData.isNotEmpty() }, "${icon.key} has path data")
            vector
        }
        assertEquals(96, vectors.map { it.name }.toSet().size, "one vector per icon")
    }

    @Test
    fun everyIconHasANonBlankUniqueSpokenNameAndEveryGroupAHeading() {
        val names = CategoryIcon.entries.map(CategoryText::iconName)
        assertTrue(names.all { it.isNotBlank() })
        assertEquals(96, names.toSet().size)
        val headings = CategoryIconGroup.entries.map(CategoryText::groupName)
        assertTrue(headings.all { it.isNotBlank() })
        assertEquals(12, headings.toSet().size)
    }

    @Test
    fun theGroupsComeInPickerOrderWithThePlannedSizes() {
        val groups = CategoryIcon.entries.map { it.group }
        assertEquals(CategoryIconGroup.entries, groups.distinct(), "declaration order is group order, each group contiguous")
        assertEquals(
            listOf(9, 7, 9, 8, 8, 7, 7, 9, 8, 7, 6, 11),
            CategoryIconGroup.entries.map { group -> groups.count { it == group } },
        )
        assertEquals(
            listOf(
                "Work and productivity", "Home and household", "Health and fitness", "Food and shopping",
                "Travel and transport", "Finance", "Education and development", "Entertainment and hobbies",
                "People and relationships", "Pets and nature", "Technology", "General",
            ),
            CategoryIconGroup.entries.map(CategoryText::groupName),
        )
        assertEquals(CategoryIconGroup.GENERAL, CategoryIcon.LABEL.group)
        assertEquals(CategoryIconGroup.NATURE, CategoryIcon.ECO.group)
    }

    @Test
    fun bothGridsFitFourToEightFortyEightDpCellsWithFourDpGaps() {
        assertEquals(4, categoryChoiceColumns(150.dp), "never fewer than four")
        assertEquals(6, categoryChoiceColumns(328.dp), "a 360 dp phone after 16 dp gutters")
        assertEquals(7, categoryChoiceColumns(360.dp))
        assertEquals(8, categoryChoiceColumns(412.dp), "eight fit exactly: 8 x 48 + 7 x 4")
        assertEquals(8, categoryChoiceColumns(608.dp), "never more than eight")
    }
}

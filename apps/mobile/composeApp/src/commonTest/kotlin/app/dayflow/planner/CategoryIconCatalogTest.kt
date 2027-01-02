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
 * and the groups come in picker order with the planned sizes.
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

    /** The icon dialog opens where the chosen icon shows: items are each group's heading and then its icons. */
    @Test
    fun theDialogOpensAtTheGroupOfTheChosenIconOrFurtherDownAtTheIcon() {
        assertEquals(0, placeInGroups(null), "an unknown icon starts at the top")
        assertEquals(0, placeInGroups(CategoryIcon.WORK), "the first heading")
        assertEquals(7, placeInGroups(CategoryIcon.FOLDER), "the seventh icon under it")
        assertEquals(10, placeInGroups(CategoryIcon.HOME), "the second heading, after nine icons")
        assertEquals(96, placeInGroups(CategoryIcon.LABEL), "the twelfth heading, after eleven and 85 icons")
        assertEquals(107, placeInGroups(CategoryIcon.PUBLIC), "the last item")
    }
}

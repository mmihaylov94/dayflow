package app.dayflow.planner

import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * How many weekday pills share a row (F001 FU4): all seven when each label fits its equal-width pill, otherwise four,
 * three, two or one, so a label is never cut. The editor content at 411 dp is about 375 dp wide and at 360 dp about
 * 324 dp; an English short weekday at 12 sp needs about 30 dp with its padding, and about 52 dp at 200% text.
 */
class WeekdayColumnsTest {

    @Test
    fun sevenFitInOneRowAtTheDefaultFont() {
        assertEquals(7, weekdayColumns(7, 375.dp, 30.dp))
        assertEquals(7, weekdayColumns(7, 324.dp, 30.dp))
    }

    @Test
    fun largeTextWrapsToRowsOfFourThenFewer() {
        assertEquals(4, weekdayColumns(7, 324.dp, 52.dp))
        assertEquals(3, weekdayColumns(7, 324.dp, 90.dp))
        assertEquals(2, weekdayColumns(7, 324.dp, 120.dp))
        assertEquals(1, weekdayColumns(7, 324.dp, 400.dp), "one per row when nothing else fits")
    }

    @Test
    fun theGapsAreCountedOnlyBetweenPills() {
        // Seven pills of exactly 40 dp with six 3 dp gaps need 298 dp.
        assertEquals(7, weekdayColumns(7, 298.dp, 40.dp))
        assertEquals(4, weekdayColumns(7, 297.dp, 40.dp))
    }
}

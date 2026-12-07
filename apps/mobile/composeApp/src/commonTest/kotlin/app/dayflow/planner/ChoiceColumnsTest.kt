package app.dayflow.planner

import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * How many option pills share a row (F001 R5): all of them when every label's longest word fits its equal-width pill,
 * otherwise fewer, down to one per row, so a word is never broken. The editor content is about 375 dp wide at 411 dp and
 * about 324 dp at 360 dp; "needed" is the longest word plus 8 dp padding on each side.
 */
class ChoiceColumnsTest {

    @Test
    fun theRepeatOptionsShareOneRowWhenTheirLongestWordFits() {
        // "Weekly" at 14 sp is about 50 dp, at 200% about 100 dp; with padding 66 and 116 dp.
        assertEquals(3, choiceColumns(3, 375.dp, 66.dp))
        assertEquals(3, choiceColumns(3, 375.dp, 116.dp))
        // At 360 dp the three pills are (324 - 10) / 3 = 104.7 dp wide.
        assertEquals(3, choiceColumns(3, 324.dp, 104.dp))
    }

    @Test
    fun aWordTooWideForItsPillTakesFewerColumnsDownToOne() {
        assertEquals(2, choiceColumns(3, 324.dp, 106.dp))
        assertEquals(2, choiceColumns(3, 324.dp, 159.dp))
        assertEquals(1, choiceColumns(3, 324.dp, 160.dp))
        assertEquals(1, choiceColumns(2, 200.dp, 400.dp), "one per row when nothing else fits")
    }

    @Test
    fun theScheduleOptionsUseTheirLongestWordNotTheWholeLabel() {
        // "Choose" at 200% needs about 120 dp with padding, well within (324 - 5) / 2 = 159.5 dp, though the whole
        // "Once per week" would not fit on one line: it wraps between words inside the pill instead.
        assertEquals(2, choiceColumns(2, 324.dp, 120.dp))
        assertEquals(2, choiceColumns(2, 324.dp, 159.dp))
        assertEquals(1, choiceColumns(2, 324.dp, 160.dp))
    }

    @Test
    fun theGapsAreCountedOnlyBetweenPills() {
        // Three pills of exactly 100 dp with two 5 dp gaps need 310 dp.
        assertEquals(3, choiceColumns(3, 310.dp, 100.dp))
        assertEquals(2, choiceColumns(3, 309.dp, 100.dp))
    }
}

package app.dayflow.planner

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp
import app.dayflow.task.Category

/**
 * The planner's icons (A-07): Google Material Icons, filled style, 24 dp, Apache License 2.0.
 *
 * Each path string is the icon's `pathData`, copied verbatim from the Material Icons vector assets bundled with
 * Android Studio 2026.2.2 (Vector Asset Studio, `images/material/icons/materialicons/<name>/baseline_<name>_24.xml`).
 * Icon versions come from that bundle's `icons_metadata.txt` and are noted beside each icon. The strings are parsed
 * at runtime by Compose's common path parser, so no icon library is needed.
 */
internal object PlannerIcons {
    /** `add`, v21. */
    val Add: ImageVector by lazy { materialIcon("Add", "M19,13h-6v6h-2v-6H5v-2h6V5h2v6h6v2z") }

    /** `check`, v18: the swipe-to-complete reveal. */
    val Check: ImageVector by lazy { materialIcon("Check", "M9,16.17L4.83,12l-1.42,1.41L9,19 21,7l-1.41,-1.41z") }

    /** `chevron_left`, v16. Mirrored in right-to-left layouts. */
    val ChevronLeft: ImageVector by lazy {
        materialIcon("ChevronLeft", "M15.41,7.41L14,6l-6,6 6,6 1.41,-1.41L10.83,12z", autoMirror = true)
    }

    /** `chevron_right`, v16. Mirrored in right-to-left layouts. */
    val ChevronRight: ImageVector by lazy {
        materialIcon("ChevronRight", "M10,6L8.59,7.41 13.17,12l-4.58,4.59L10,18l6,-6z", autoMirror = true)
    }

    /** `delete`, v17: the editor's delete button and the swipe-to-delete reveal. */
    val Delete: ImageVector by lazy {
        materialIcon("Delete", "M6,19c0,1.1 0.9,2 2,2h8c1.1,0 2,-0.9 2,-2V7H6v12zM19,4h-3.5l-1,-1h-5l-1,1H5v2h14V4z")
    }

    /** `expand_more`, v14. Rotated half a turn while a category is expanded. */
    val ExpandMore: ImageVector by lazy { materialIcon("ExpandMore", "M16.59,8.59L12,13.17 7.41,8.59 6,10l6,6 6,-6z") }

    /** `undo`, v13: the swipe-to-reopen reveal. Mirrored in right-to-left layouts. */
    val Reopen: ImageVector by lazy {
        materialIcon(
            "Reopen",
            "M12.5,8c-2.65,0 -5.05,0.99 -6.9,2.6L2,7v9h9l-3.62,-3.62c1.39,-1.16 3.16,-1.88 5.12,-1.88 " +
                "3.54,0 6.55,2.31 7.6,5.5l2.37,-0.78C21.08,11.03 17.15,8 12.5,8z",
            autoMirror = true,
        )
    }

    /** `work`, v12: Work Tasks. */
    private val Work: ImageVector by lazy {
        materialIcon(
            "Work",
            "M20,6h-4L16,4c0,-1.11 -0.89,-2 -2,-2h-4c-1.11,0 -2,0.89 -2,2v2L4,6c-1.11,0 -1.99,0.89 -1.99,2L2,19c0,1.11 " +
                "0.89,2 2,2h16c1.11,0 2,-0.89 2,-2L22,8c0,-1.11 -0.89,-2 -2,-2zM14,6h-4L10,4h4v2z",
        )
    }

    /** `school`, v12: Personal Development. */
    private val School: ImageVector by lazy {
        materialIcon("School", "M5,13.18v4L12,21l7,-3.82v-4L12,17l-7,-3.82zM12,3L1,9l11,6 9,-4.91V17h2V9L12,3z")
    }

    /** `event`, v19: Events. */
    private val Event: ImageVector by lazy {
        materialIcon(
            "Event",
            "M17,12h-5v5h5v-5zM16,1v2L8,3L8,1L6,1v2L5,3c-1.11,0 -1.99,0.9 -1.99,2L3,19c0,1.1 0.89,2 2,2h14c1.1,0 2,-0.9 " +
                "2,-2L21,5c0,-1.1 -0.9,-2 -2,-2h-1L18,1h-2zM19,19L5,19L5,8h14v11z",
        )
    }

    /** `shopping_cart`, v18: Shopping. */
    private val ShoppingCart: ImageVector by lazy {
        materialIcon(
            "ShoppingCart",
            "M7,18c-1.1,0 -1.99,0.9 -1.99,2S5.9,22 7,22s2,-0.9 2,-2 -0.9,-2 -2,-2zM1,2v2h2l3.6,7.59 -1.35,2.45c-0.16,0.28 " +
                "-0.25,0.61 -0.25,0.96 0,1.1 0.9,2 2,2h12v-2L7.42,15c-0.14,0 -0.25,-0.11 -0.25,-0.25l0.03,-0.12 " +
                "0.9,-1.63h7.45c0.75,0 1.41,-0.41 1.75,-1.03l3.58,-6.49c0.08,-0.14 0.12,-0.31 0.12,-0.48 0,-0.55 " +
                "-0.45,-1 -1,-1L5.21,4l-0.94,-2L1,2zM17,18c-1.1,0 -1.99,0.9 -1.99,2s0.89,2 1.99,2 2,-0.9 2,-2 -0.9,-2 -2,-2z",
        )
    }

    /** `shuffle`, v14: Random. */
    private val Shuffle: ImageVector by lazy {
        materialIcon(
            "Shuffle",
            "M10.59,9.17L5.41,4 4,5.41l5.17,5.17 1.42,-1.41zM14.5,4l2.04,2.04L4,18.59 5.41,20 17.96,7.46 20,9.5L20,4h-5.5zM" +
                "14.83,13.41l-1.41,1.41 3.13,3.13L14.5,20L20,20v-5.5l-2.04,2.04 -3.13,-3.13z",
        )
    }

    /** `fitness_center`, v12: Fitness. */
    private val FitnessCenter: ImageVector by lazy {
        materialIcon(
            "FitnessCenter",
            "M20.57,14.86L22,13.43 20.57,12 17,15.57 8.43,7 12,3.43 10.57,2 9.14,3.43 7.71,2 5.57,4.14 4.14,2.71 " +
                "2.71,4.14l1.43,1.43L2,7.71l1.43,1.43L2,10.57 3.43,12 7,8.43 15.57,17 12,20.57 13.43,22l1.43,-1.43L16.29," +
                "22l2.14,-2.14 1.43,1.43 1.43,-1.43 -1.43,-1.43L22,16.29z",
        )
    }

    fun forCategory(category: Category): ImageVector = when (category) {
        Category.WORK_TASKS -> Work
        Category.PERSONAL_DEVELOPMENT -> School
        Category.EVENTS -> Event
        Category.SHOPPING -> ShoppingCart
        Category.RANDOM -> Shuffle
        Category.FITNESS -> FitnessCenter
    }
}

/** A 24 dp Material icon from SVG path data; `Icon` tints it with the content colour. */
private fun materialIcon(name: String, pathData: String, autoMirror: Boolean = false): ImageVector =
    ImageVector.Builder(
        name = name,
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
        autoMirror = autoMirror,
    )
        .addPath(pathData = addPathNodes(pathData), fill = SolidColor(Color.Black))
        .build()

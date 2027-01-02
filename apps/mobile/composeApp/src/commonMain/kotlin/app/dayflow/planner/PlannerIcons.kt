package app.dayflow.planner

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp
import app.dayflow.task.CategoryIcon

/**
 * The planner's icons (A-07, P-12): Google Material Icons, 24 dp, Apache License 2.0. Controls use the filled set; the
 * category icons and Back use the outlined set (D-31).
 *
 * Each path string is the icon's `pathData`, copied verbatim from the Material Icons vector assets bundled with
 * Android Studio 2026.2.2 (Vector Asset Studio, inside `plugins/android/lib/android.jar`): filled icons from
 * `images/material/icons/materialicons/<name>/baseline_<name>_24.xml`, outlined icons from
 * `images/material/icons/materialiconsoutlined/<name>/outline_<name>_24.xml`. Icon versions come from that bundle's
 * `icons_metadata.txt` and are noted beside each icon. The one icon missing from that bundle, the outlined `eco` leaf,
 * comes verbatim from the google/material-design-icons repository at a pinned commit, noted beside it. The `inbox`
 * and `notifications` icons (plan 003) carry their own source notes. The Lists icons (`more_vert`, `close`), the
 * navigation icons (`account_circle`, `calendar_view_week`) and the Profile page icons (`person`, `checklist`, `history`,
 * `pending_actions`, `import_export`, `grid_view`, `tune`, `logout`) come from the same Android Studio bundle as the
 * others. The strings are parsed at runtime by Compose's common path parser, so no icon library is needed.
 */
internal object PlannerIcons {
    /** `add`, v21. */
    val Add: ImageVector by lazy { materialIcon("Add", "M19,13h-6v6h-2v-6H5v-2h6V5h2v6h6v2z") }

    /**
     * `warning`, outlined set (an outlined triangle with "!"): the High priority glyph (post-v2 smoke fixes, the accepted
     * prototype's `paths.PriorityHigh`). It replaces the earlier upward arrow.
     */
    val PriorityHigh: ImageVector by lazy {
        materialIcon("PriorityHigh", "M12,5.99L19.53,19H4.47L12,5.99M12,2L1,21h22L12,2zM13,16h-2v2h2v-2zM13,10h-2v4h2v-4z")
    }

    /**
     * `keyboard_double_arrow_down`, baseline: the Low priority glyph (post-v2 smoke fixes, the prototype's
     * `paths.PriorityLow`). It replaces the earlier downward arrow; the two shapes differ without colour.
     */
    val PriorityLow: ImageVector by lazy {
        materialIcon(
            "PriorityLow",
            "M18,6.41L16.59,5L12,9.58L7.41,5L6,6.41l6,6L18,6.41zM18,13l-1.41,-1.41L12,16.17l-4.59,-4.58L6,13l6,6L18,13z",
        )
    }

    /** `check`, v18: the swipe-to-complete reveal. */
    val Check: ImageVector by lazy { materialIcon("Check", "M9,16.17L4.83,12l-1.42,1.41L9,19 21,7l-1.41,-1.41z") }

    /** `chevron_left`, v16. Mirrored in right-to-left layouts. */
    val ChevronLeft: ImageVector by lazy {
        materialIcon("ChevronLeft", "M15.41,7.41L14,6l-6,6 6,6 1.41,-1.41L10.83,12z", autoMirror = true)
    }

    /** `chevron_right`, v16: next week and a collapsed category. Mirrored in right-to-left layouts. */
    val ChevronRight: ImageVector by lazy {
        materialIcon("ChevronRight", "M10,6L8.59,7.41 13.17,12l-4.58,4.59L10,18l6,-6z", autoMirror = true)
    }

    /** `delete`, v17: the editor's delete button and the swipe-to-delete reveal. */
    val Delete: ImageVector by lazy {
        materialIcon("Delete", "M6,19c0,1.1 0.9,2 2,2h8c1.1,0 2,-0.9 2,-2V7H6v12zM19,4h-3.5l-1,-1h-5l-1,1H5v2h14V4z")
    }

    /**
     * `content_copy`, v17 (Android Studio bundle, `materialicons/content_copy/baseline_content_copy_24.xml`): the task
     * and subtask menus' Clone (V2 section 2, prototype `paths.ContentCopy`).
     */
    val ContentCopy: ImageVector by lazy {
        materialIcon(
            "ContentCopy",
            "M16,1L4,1c-1.1,0 -2,0.9 -2,2v14h2L4,3h12L16,1zM19,5L8,5c-1.1,0 -2,0.9 -2,2v14c0,1.1 0.9,2 2,2h11c1.1,0 " +
                "2,-0.9 2,-2L21,7c0,-1.1 -0.9,-2 -2,-2zM19,21L8,21L8,7h11v14z",
        )
    }

    /**
     * `north_east`, v7 (Android Studio bundle, `materialicons/north_east/baseline_north_east_24.xml`): the subtask menu's
     * "Convert to task" (prototype `paths.NorthEast`).
     */
    val NorthEast: ImageVector by lazy { materialIcon("NorthEast", "M9,5v2h6.59L4,18.59L5.41,20L17,8.41V15h2V5H9z") }

    /**
     * `drag_indicator`, v15 (Android Studio bundle, `materialicons/drag_indicator/baseline_drag_indicator_24.xml`): an
     * editor subtask row's reorder handle (prototype `paths.DragIndicator`).
     */
    val DragIndicator: ImageVector by lazy {
        materialIcon(
            "DragIndicator",
            "M11,18c0,1.1 -0.9,2 -2,2s-2,-0.9 -2,-2 0.9,-2 2,-2 2,0.9 2,2zM9,10c-1.1,0 -2,0.9 -2,2s0.9,2 2,2 2,-0.9 " +
                "2,-2 -0.9,-2 -2,-2zM9,4c-1.1,0 -2,0.9 -2,2s0.9,2 2,2 2,-0.9 2,-2 -0.9,-2 -2,-2zM15,8c1.1,0 2,-0.9 " +
                "2,-2s-0.9,-2 -2,-2 -2,0.9 -2,2 0.9,2 2,2zM15,10c-1.1,0 -2,0.9 -2,2s0.9,2 2,2 2,-0.9 2,-2 -0.9,-2 " +
                "-2,-2zM15,16c-1.1,0 -2,0.9 -2,2s0.9,2 2,2 2,-0.9 2,-2 -0.9,-2 -2,-2z",
        )
    }

    /** `expand_more`, v14: an expanded category. */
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

    /**
     * `inbox` (filled set): the bottom bar's Backlog tab (the vector keeps its Material name). Path data of the baseline Material icon
     * (google/material-design-icons, `src/content/inbox/materialicons/24px.svg`, Apache License 2.0); the bundle version
     * was not recorded when it was copied (plan 003, phase 2).
     */
    val Inbox: ImageVector by lazy {
        materialIcon(
            "Inbox",
            "M19,3H4.99c-1.11,0 -1.98,0.89 -1.98,2L3,19c0,1.1 0.88,2 1.99,2H19c1.1,0 2,-0.9 2,-2V5c0,-1.11 -0.9,-2 -2,-2z" +
                "M19,15h-4c0,1.66 -1.35,3 -3,3s-3,-1.34 -3,-3H4.99V5H19v10z",
        )
    }

    /**
     * `notifications` (filled set): the bell on rows with an upcoming reminder. Path data of the baseline Material icon
     * (google/material-design-icons, `src/social/notifications/materialicons/24px.svg`, Apache License 2.0); the bundle
     * version was not recorded when it was copied (plan 003, phase 2).
     */
    val Notifications: ImageVector by lazy {
        materialIcon(
            "Notifications",
            "M12,22c1.1,0 2,-0.9 2,-2h-4c0,1.1 0.89,2 2,2zM18,16v-5c0,-3.07 -1.64,-5.64 -4.5,-6.32L13.5,4" +
                "c0,-0.83 -0.67,-1.5 -1.5,-1.5s-1.5,0.67 -1.5,1.5v0.68C7.63,5.36 6,7.92 6,11v5l-2,2v1h16v-1l-2,-2z",
        )
    }

    /** `more_vert`, v19: a list row's or list item's menu of actions. */
    val MoreVert: ImageVector by lazy {
        materialIcon(
            "MoreVert",
            "M12,8c1.1,0 2,-0.9 2,-2s-0.9,-2 -2,-2 -2,0.9 -2,2 0.9,2 2,2zM12,10c-1.1,0 -2,0.9 -2,2s0.9,2 2,2 2,-0.9 " +
                "2,-2 -0.9,-2 -2,-2zM12,16c-1.1,0 -2,0.9 -2,2s0.9,2 2,2 2,-0.9 2,-2 -0.9,-2 -2,-2z",
        )
    }

    /** `close`, v19: removes a trip's one-off extra. */
    val Close: ImageVector by lazy {
        materialIcon(
            "Close",
            "M19,6.41L17.59,5 12,10.59 6.41,5 5,6.41 10.59,12 5,17.59 6.41,19 12,13.41 17.59,19 19,17.59 13.41,12z",
        )
    }

    /** `account_circle`, v17 (outlined set): the bottom bar's Profile. */
    val Profile: ImageVector by lazy {
        materialIcon(
            "AccountCircle",
            "M12,2C6.48,2 2,6.48 2,12s4.48,10 10,10 10,-4.48 10,-10S17.52,2 12,2zM7.07,18.28c0.43,-0.9 3.05,-1.78 " +
                "4.93,-1.78s4.51,0.88 4.93,1.78C15.57,19.36 13.86,20 12,20s-3.57,-0.64 -4.93,-1.72zM18.36,16.83c-1.43," +
                "-1.74 -4.9,-2.33 -6.36,-2.33s-4.93,0.59 -6.36,2.33C4.62,15.49 4,13.82 4,12c0,-4.41 3.59,-8 8,-8s8,3.59 " +
                "8,8c0,1.82 -0.62,3.49 -1.64,4.83zM12,6c-1.94,0 -3.5,1.56 -3.5,3.5S10.06,13 12,13s3.5,-1.56 3.5,-3.5" +
                "S13.94,6 12,6zM12,11c-0.83,0 -1.5,-0.67 -1.5,-1.5S11.17,8 12,8s1.5,0.67 1.5,1.5S12.83,11 12,11z",
        )
    }

    /** `calendar_view_week`, v10 (filled set): the bottom bar's Weekly. */
    val Weekly: ImageVector by lazy {
        materialIcon(
            "CalendarViewWeek",
            "M20,4H4C2.9,4 2,4.9 2,6v12c0,1.1 0.9,2 2,2h16c1.1,0 2,-0.9 2,-2V6C22,4.9 21.1,4 20,4zM13,6h2.5v12H13V6z" +
                "M11,18H8.5V6H11V18zM4,6h2.5v12H4V6zM20,18h-2.5V6H20V18z",
        )
    }

    /** `person`, v17 (filled set): the Profile card's generic avatar. */
    val Person: ImageVector by lazy {
        materialIcon(
            "Person",
            "M12,12c2.21,0 4,-1.79 4,-4s-1.79,-4 -4,-4 -4,1.79 -4,4 1.79,4 4,4zM12,14c-2.67,0 -8,1.34 -8,4v2h16v-2" +
                "c0,-2.66 -5.33,-4 -8,-4z",
        )
    }

    /** `checklist`, v3 (outlined set): the Profile page's Lists. */
    val Lists: ImageVector by lazy {
        materialIcon(
            "Checklist",
            "M22,7h-9v2h9V7zM22,15h-9v2h9V15zM5.54,11L2,7.46l1.41,-1.41l2.12,2.12l4.24,-4.24l1.41,1.41L5.54,11z" +
                "M5.54,19L2,15.46l1.41,-1.41l2.12,2.12l4.24,-4.24l1.41,1.41L5.54,19z",
        )
    }

    /** `history`, v12 (outlined set): the Profile page's Completion history. */
    val History: ImageVector by lazy {
        materialIcon(
            "History",
            "M13,3c-4.97,0 -9,4.03 -9,9L1,12l3.89,3.89 0.07,0.14L9,12L6,12c0,-3.87 3.13,-7 7,-7s7,3.13 7,7 -3.13,7 " +
                "-7,7c-1.93,0 -3.68,-0.79 -4.94,-2.06l-1.42,1.42C8.27,19.99 10.51,21 13,21c4.97,0 9,-4.03 9,-9s-4.03," +
                "-9 -9,-9zM12,8v5l4.25,2.52 0.77,-1.28 -3.52,-2.09L13.5,8z",
        )
    }

    /** `pending_actions`, v7 (outlined set): the Profile page's Review unfinished tasks. */
    val Review: ImageVector by lazy {
        materialIcon(
            "PendingActions",
            "M17,12c-2.76,0 -5,2.24 -5,5s2.24,5 5,5c2.76,0 5,-2.24 5,-5S19.76,12 17,12zM18.65,19.35l-2.15,-2.15V14h1" +
                "v2.79l1.85,1.85L18.65,19.35zM18,3h-3.18C14.4,1.84 13.3,1 12,1S9.6,1.84 9.18,3H6C4.9,3 4,3.9 4,5v15" +
                "c0,1.1 0.9,2 2,2h6.11c-0.59,-0.57 -1.07,-1.25 -1.42,-2H6V5h2v3h8V5h2v5.08c0.71,0.1 1.38,0.31 2,0.6V5" +
                "C20,3.9 19.1,3 18,3zM12,5c-0.55,0 -1,-0.45 -1,-1c0,-0.55 0.45,-1 1,-1c0.55,0 1,0.45 1,1C13,4.55 " +
                "12.55,5 12,5z",
        )
    }

    /** `outlined_flag` (outlined set): the Profile page's Goals (V2 section 4). */
    val Goals: ImageVector by lazy {
        materialIcon("OutlinedFlag", "M14,6l-1,-2H5v17h2v-7h5l1,2h7V6h-6zM18,14h-4l-1,-2H7V6h5l1,2h5v6z")
    }

    /** `pause`: a paused goal. */
    val Pause: ImageVector by lazy { materialIcon("Pause", "M6,19h4V5H6v14zM14,5v14h4V5h-4z") }

    /** `link_off`: takes a task off its goal. */
    val LinkOff: ImageVector by lazy {
        materialIcon(
            "LinkOff",
            "M17,7h-4v1.9h4c1.71,0 3.1,1.39 3.1,3.1 0,1.43 -0.98,2.63 -2.31,2.98l1.46,1.46C20.88,15.61 22,13.95 22,12c0," +
                "-2.76 -2.24,-5 -5,-5zM16,11h-2.19l2,2H16zM2,4.27l3.11,3.11C3.29,8.12 2,9.91 2,12c0,2.76 2.24,5 5,5h4v-1.9" +
                "H7c-1.71,0 -3.1,-1.39 -3.1,-3.1 0,-1.59 1.21,-2.9 2.76,-3.07L8.73,11H8v2h2.73L13,15.27V17h1.73l4.01,4L20," +
                "19.74 3.27,3 2,4.27z",
        )
    }

    /**
     * `import_export`, v12 (outlined set, `materialiconsoutlined/import_export/outline_import_export_24.xml` in the same
     * Android Studio bundle): the Profile page's Backup and restore (v2 section 5). Two arrows, no cloud: the file stays
     * local.
     */
    val Backup: ImageVector by lazy {
        materialIcon("ImportExport", "M9,3L5,6.99h3L8,14h2L10,6.99h3L9,3zM16,17.01L16,10h-2v7.01h-3L15,21l4,-3.99h-3z")
    }

    /** `cloud_off` (outlined set): synchronization without a connection (V3-16). */
    val CloudOff: ImageVector by lazy {
        materialIcon(
            "CloudOff",
            "M19.35,10.04C18.67,6.59 15.64,4 12,4c-1.48,0 -2.85,0.43 -4.01,1.17l1.46,1.46C10.21,6.23 11.08,6 12,6c3.04,0 5.5,2.46 5.5,5.5v0.5H19" +
                "c1.66,0 3,1.34 3,3 0,1.13 -0.64,2.11 -1.56,2.62l1.45,1.45C23.16,18.16 24,16.68 24,15c0,-2.64 -2.05,-4.78 -4.65,-4.96z" +
                "M3,5.27l2.75,2.74C2.56,8.15 0,10.77 0,14c0,3.31 2.69,6 6,6h11.73l2,2L21,20.73 4.27,4 3,5.27z" +
                "M7.73,10l8,8H6c-2.21,0 -4,-1.79 -4,-4s1.79,-4 4,-4h1.73z",
        )
    }

    /** `schedule` (outlined set): changes that wait to be synchronized (V3-16). */
    val Pending: ImageVector by lazy {
        materialIcon(
            "Pending",
            "M11.99,2C6.47,2 2,6.48 2,12s4.47,10 9.99,10C17.52,22 22,17.52 22,12S17.52,2 11.99,2z" +
                "M12,20c-4.42,0 -8,-3.58 -8,-8s3.58,-8 8,-8 8,3.58 8,8 -3.58,8 -8,8zM12.5,7H11v6l5.25,3.15 0.75,-1.23 -4.5,-2.67z",
        )
    }

    /** `grid_view`, v12 (outlined set): the Profile page's Categories row (enabled since V2 section 3). */
    val Categories: ImageVector by lazy {
        materialIcon(
            "GridView",
            "M3,3v8h8V3H3zM9,9H5V5h4V9zM3,13v8h8v-8H3zM9,19H5v-4h4V19zM13,3v8h8V3H13zM19,9h-4V5h4V9zM13,13v8h8v-8H13z" +
                "M19,19h-4v-4h4V19z",
        )
    }

    /** `tune`, v12 (outlined set): the Profile page's disabled Profile settings. */
    val Settings: ImageVector by lazy {
        materialIcon(
            "Tune",
            "M3,17v2h6v-2L3,17zM3,5v2h10L13,5L3,5zM13,21v-2h8v-2h-8v-2h-2v6h2zM7,9v2L3,11v2h4v2h2L9,9L7,9z" +
                "M21,13v-2L11,11v2h10zM15,9h2L17,7h4L21,5h-4L17,3h-2v6z",
        )
    }

    /** `logout`, v12 (outlined set): the Profile page's disabled Log out. Mirrored in right-to-left layouts. */
    val LogOut: ImageVector by lazy {
        materialIcon(
            "Logout",
            "M17,8l-1.41,1.41L17.17,11H9v2h8.17l-1.58,1.58L17,16l4,-4L17,8zM5,5h7V3H5C3.9,3 3,3.9 3,5v14c0,1.1 0.9,2 " +
                "2,2h7v-2H5V5z",
            autoMirror = true,
        )
    }

    /** `arrow_back`, v17 (outlined set): the editor's Back button. Mirrored in right-to-left layouts. */
    val ArrowBack: ImageVector by lazy {
        materialIcon("ArrowBack", "M20,11H7.83l5.59,-5.59L12,4l-8,8 8,8 1.41,-1.41L7.83,13H20v-2z", autoMirror = true)
    }

    /**
     * `work_outline`, v12 (outlined set): Work Tasks, the briefcase. The outlined set's `work` is a solid briefcase, so
     * the hollow `work_outline` is the outline form.
     */
    private val Work: ImageVector by lazy {
        materialIcon(
            "WorkOutline",
            "M14,6L14,4h-4v2h4zM4,8v11h16L20,8L4,8zM20,6c1.11,0 2,0.89 2,2v11c0,1.11 -0.89,2 -2,2L4,21c-1.11,0 -2,-0.89 " +
                "-2,-2l0.01,-11c0,-1.11 0.88,-2 1.99,-2h4L8,4c0,-1.11 0.89,-2 2,-2h4c1.11,0 2,0.89 2,2v2h4z",
        )
    }

    /**
     * `eco` (outlined): Personal Development, the leaf (T-05). Not in the Android Studio bundle, so copied verbatim from
     * google/material-design-icons, `src/action/eco/materialiconsoutlined/24px.svg` at commit
     * 10ecc14790612ca8fd164e3f4ffe9c16fc50d5b7 (Apache License 2.0); the SVG's transparent bounding rect is omitted.
     */
    private val Eco: ImageVector by lazy {
        materialIcon(
            "Eco",
            "M6.05,8.05c-2.73,2.73-2.73,7.17,0,9.9C7.42,19.32,9.21,20,11,20s3.58-0.68,4.95-2.05C19.43,14.47,20,4,20,4 " +
                "S9.53,4.57,6.05,8.05z M14.54,16.54C13.59,17.48,12.34,18,11,18c-0.89,0-1.73-0.25-2.48-0.68c0.92-2.88," +
                "2.62-5.41,4.88-7.32 c-2.63,1.36-4.84,3.46-6.37,6c-1.48-1.96-1.35-4.75,0.44-6.54C9.21,7.72,14.04,6.65," +
                "17.8,6.2C17.35,9.96,16.28,14.79,14.54,16.54z",
        )
    }

    /** `event`, v19 (outlined set): Events, the calendar. */
    private val Event: ImageVector by lazy {
        materialIcon(
            "Event",
            "M19,4h-1L18,2h-2v2L8,4L8,2L6,2v2L5,4c-1.11,0 -1.99,0.9 -1.99,2L3,20c0,1.1 0.89,2 2,2h14c1.1,0 2,-0.9 " +
                "2,-2L21,6c0,-1.1 -0.9,-2 -2,-2zM19,20L5,20L5,10h14v10zM19,8L5,8L5,6h14v2zM12,13h5v5h-5z",
        )
    }

    /** `shopping_cart`, v18 (outlined set): Shopping, the cart. */
    private val ShoppingCart: ImageVector by lazy {
        materialIcon(
            "ShoppingCart",
            "M15.55,13c0.75,0 1.41,-0.41 1.75,-1.03l3.58,-6.49c0.37,-0.66 -0.11,-1.48 -0.87,-1.48L5.21,4l-0.94,-2L1,2v2h2" +
                "l3.6,7.59 -1.35,2.44C4.52,15.37 5.48,17 7,17h12v-2L7,15l1.1,-2h7.45zM6.16,6h12.15l-2.76,5L8.53,11L6.16," +
                "6zM7,18c-1.1,0 -1.99,0.9 -1.99,2S5.9,22 7,22s2,-0.9 2,-2 -0.9,-2 -2,-2zM17,18c-1.1,0 -1.99,0.9 -1.99,2" +
                "s0.89,2 1.99,2 2,-0.9 2,-2 -0.9,-2 -2,-2z",
        )
    }

    /** `auto_awesome`, v14 (outlined set, three paths): Random, the sparkle. */
    private val AutoAwesome: ImageVector by lazy {
        materialIcon(
            "AutoAwesome",
            "M19,9l1.25,-2.75l2.75,-1.25l-2.75,-1.25l-1.25,-2.75l-1.25,2.75l-2.75,1.25l2.75,1.25z",
            "M19,15l-1.25,2.75l-2.75,1.25l2.75,1.25l1.25,2.75l1.25,-2.75l2.75,-1.25l-2.75,-1.25z",
            "M11.5,9.5L9,4L6.5,9.5L1,12l5.5,2.5L9,20l2.5,-5.5L17,12L11.5,9.5zM9.99,12.99L9,15.17l-0.99,-2.18L5.83,12" +
                "l2.18,-0.99L9,8.83l0.99,2.18L12.17,12L9.99,12.99z",
        )
    }

    /** `fitness_center`, v12 (outlined set): Fitness, the dumbbell. */
    private val FitnessCenter: ImageVector by lazy {
        materialIcon(
            "FitnessCenter",
            "M20.57,14.86L22,13.43 20.57,12 17,15.57 8.43,7 12,3.43 10.57,2 9.14,3.43 7.71,2 5.57,4.14 4.14,2.71 " +
                "2.71,4.14l1.43,1.43L2,7.71l1.43,1.43L2,10.57 3.43,12 7,8.43 15.57,17 12,20.57 13.43,22l1.43,-1.43L16.29," +
                "22l2.14,-2.14 1.43,1.43 1.43,-1.43 -1.43,-1.43L22,16.29l-1.43,-1.43z",
        )
    }

    /**
     * `label` (outlined set; the path is the prototype's `paths.Label`, Material Icons `outline_label_24`): the default
     * icon of a category the user creates and of a row whose category is unknown (V2 section 3).
     */
    private val Label: ImageVector by lazy {
        materialIcon(
            "Label",
            "M17.63,5.84C17.27,5.33 16.67,5 16,5L5,5.01C3.9,5.01 3,5.9 3,7v10c0,1.1 0.9,1.99 2,1.99L16,19c0.67,0 " +
                "1.27,-0.33 1.63,-0.84L22,12l-4.37,-6.16zM16,17H5V7h11l3.55,5L16,17z",
        )
    }

    // V2 section 3, copied from the accepted prototype (`paths.*`, Material Icons): `search` (baseline) for Search,
    // `filter_list` (baseline) for Filters, `visibility` and `visibility_off` (outlined) for Show completed, `edit`
    // (baseline) for Rename. The category handle reuses [DragIndicator].

    val Search: ImageVector by lazy {
        materialIcon(
            "Search",
            "M15.5,14h-0.79l-0.28,-0.27C15.41,12.59 16,11.11 16,9.5 16,5.91 13.09,3 9.5,3S3,5.91 3,9.5 5.91,16 9.5,16" +
                "c1.61,0 3.09,-0.59 4.23,-1.57l0.27,0.28v0.79l5,4.99L20.49,19l-4.99,-5zM9.5,14C7.01,14 5,11.99 5,9.5" +
                "S7.01,5 9.5,5 14,7.01 14,9.5 11.99,14 9.5,14z",
        )
    }

    val FilterList: ImageVector by lazy {
        materialIcon("FilterList", "M10,18h4v-2h-4v2zM3,6v2h18L21,6L3,6zM6,13h12v-2L6,11v2z")
    }

    val Visibility: ImageVector by lazy {
        materialIcon(
            "Visibility",
            "M12,6c3.79,0 7.17,2.13 8.82,5.5C19.17,14.87 15.79,17 12,17s-7.17,-2.13 -8.82,-5.5C4.83,8.13 8.21,6 12,6" +
                "m0,-2C7,4 2.73,7.11 1,11.5 2.73,15.89 7,19 12,19s9.27,-3.11 11,-7.5C21.27,7.11 17,4 12,4zM12,9" +
                "c1.38,0 2.5,1.12 2.5,2.5S13.38,14 12,14s-2.5,-1.12 -2.5,-2.5S10.62,9 12,9m0,-2c-2.48,0 -4.5,2.02 -4.5,4.5" +
                "S9.52,16 12,16s4.5,-2.02 4.5,-4.5S14.48,7 12,7z",
        )
    }

    val VisibilityOff: ImageVector by lazy {
        materialIcon(
            "VisibilityOff",
            "M12,6c3.79,0 7.17,2.13 8.82,5.5 -0.59,1.22 -1.42,2.27 -2.41,3.12l1.41,1.41c1.39,-1.23 2.49,-2.77 3.18,-4.53" +
                "C21.27,7.11 17,4 12,4c-1.27,0 -2.49,0.2 -3.64,0.57l1.65,1.65C10.66,6.09 11.32,6 12,6zM10.93,7.14L13,9.21" +
                "c0.57,0.25 1.03,0.71 1.28,1.28l2.07,2.07c0.08,-0.34 0.14,-0.7 0.14,-1.07C16.5,9.01 14.48,7 12,7" +
                "c-0.37,0 -0.72,0.05 -1.07,0.14zM2.01,3.87l2.68,2.68C3.06,7.83 1.77,9.53 1,11.5 2.73,15.89 7,19 12,19" +
                "c1.52,0 2.98,-0.29 4.32,-0.82l3.42,3.42 1.41,-1.41L3.42,2.45 2.01,3.87zM9.51,11.37l2.61,2.61" +
                "c-0.04,0.01 -0.08,0.02 -0.12,0.02 -1.38,0 -2.5,-1.12 -2.5,-2.5 0,-0.05 0.01,-0.08 0.01,-0.13zM6.11,7.97" +
                "l1.75,1.75c-0.23,0.55 -0.36,1.15 -0.36,1.78 0,2.48 2.02,4.5 4.5,4.5 0.63,0 1.23,-0.13 1.77,-0.36l0.98,0.98" +
                "c-0.88,0.24 -1.8,0.38 -2.75,0.38 -3.79,0 -7.17,-2.13 -8.82,-5.5 0.7,-1.43 1.72,-2.61 2.93,-3.53z",
        )
    }

    /** `error_outline`: an account problem (V3-14, the prototype's `paths.ErrorOutline`). */
    val ErrorOutline: ImageVector by lazy {
        materialIcon(
            "ErrorOutline",
            "M11,15h2v2h-2zM11,7h2v6h-2zM11.99,2C6.47,2 2,6.48 2,12s4.47,10 9.99,10C17.52,22 22,17.52 22,12S17.52,2 11.99,2z" +
                "M12,20c-4.42,0 -8,-3.58 -8,-8s3.58,-8 8,-8 8,3.58 8,8 -3.58,8 -8,8z",
        )
    }

    /** `info`, outlined set: a neutral account note (V3-14, the prototype's `paths.InfoOutline`). */
    val InfoOutline: ImageVector by lazy {
        materialIcon(
            "InfoOutline",
            "M11,7h2v2h-2zM11,11h2v6h-2zM12,2C6.48,2 2,6.48 2,12s4.48,10 10,10 10,-4.48 10,-10S17.52,2 12,2z" +
                "M12,20c-4.41,0 -8,-3.59 -8,-8s3.59,-8 8,-8 8,3.59 8,8 -3.59,8 -8,8z",
        )
    }

    val Edit: ImageVector by lazy {
        materialIcon(
            "Edit",
            "M3,17.25V21h3.75L17.81,9.94l-3.75,-3.75L3,17.25zM20.71,7.04c0.39,-0.39 0.39,-1.02 0,-1.41l-2.34,-2.34" +
                "c-0.39,-0.39 -1.02,-0.39 -1.41,0l-1.83,1.83 3.75,3.75 1.83,-1.83z",
        )
    }

    /**
     * The outline icon of a category's stored [icon] key (V2 section 3); [CategoryIcon.LABEL] is the default. The seven
     * original icons are drawn here; the 89 added in V2.1 come from [CategoryIconVectors].
     */
    fun forCategory(icon: CategoryIcon): ImageVector = when (icon) {
        CategoryIcon.WORK -> Work
        CategoryIcon.ECO -> Eco
        CategoryIcon.EVENT -> Event
        CategoryIcon.SHOPPING -> ShoppingCart
        CategoryIcon.SPARKLE -> AutoAwesome
        CategoryIcon.FITNESS -> FitnessCenter
        CategoryIcon.LABEL -> Label
        CategoryIcon.GROUPS -> CategoryIconVectors.Groups
        CategoryIcon.ASSIGNMENT -> CategoryIconVectors.Assignment
        CategoryIcon.TASK_ALT -> CategoryIconVectors.TaskAlt
        CategoryIcon.LIGHTBULB -> CategoryIconVectors.Lightbulb
        CategoryIcon.FOLDER -> CategoryIconVectors.Folder
        CategoryIcon.SCHEDULE -> CategoryIconVectors.Schedule
        CategoryIcon.CALL -> CategoryIconVectors.Call
        CategoryIcon.HOME -> CategoryIconVectors.Home
        CategoryIcon.CLEANING_SERVICES -> CategoryIconVectors.CleaningServices
        CategoryIcon.LOCAL_LAUNDRY_SERVICE -> CategoryIconVectors.LocalLaundryService
        CategoryIcon.HANDYMAN -> CategoryIconVectors.Handyman
        CategoryIcon.YARD -> CategoryIconVectors.Yard
        CategoryIcon.KITCHEN -> CategoryIconVectors.Kitchen
        CategoryIcon.BED -> CategoryIconVectors.Bed
        CategoryIcon.DIRECTIONS_RUN -> CategoryIconVectors.DirectionsRun
        CategoryIcon.DIRECTIONS_BIKE -> CategoryIconVectors.DirectionsBike
        CategoryIcon.POOL -> CategoryIconVectors.Pool
        CategoryIcon.SELF_IMPROVEMENT -> CategoryIconVectors.SelfImprovement
        CategoryIcon.LOCAL_HOSPITAL -> CategoryIconVectors.LocalHospital
        CategoryIcon.MEDICATION -> CategoryIconVectors.Medication
        CategoryIcon.SPA -> CategoryIconVectors.Spa
        CategoryIcon.BEDTIME -> CategoryIconVectors.Bedtime
        CategoryIcon.SHOPPING_BAG -> CategoryIconVectors.ShoppingBag
        CategoryIcon.STOREFRONT -> CategoryIconVectors.Storefront
        CategoryIcon.RESTAURANT -> CategoryIconVectors.Restaurant
        CategoryIcon.LOCAL_CAFE -> CategoryIconVectors.LocalCafe
        CategoryIcon.SOUP_KITCHEN -> CategoryIconVectors.SoupKitchen
        CategoryIcon.OUTDOOR_GRILL -> CategoryIconVectors.OutdoorGrill
        CategoryIcon.LOCAL_BAR -> CategoryIconVectors.LocalBar
        CategoryIcon.FLIGHT -> CategoryIconVectors.Flight
        CategoryIcon.DIRECTIONS_CAR -> CategoryIconVectors.DirectionsCar
        CategoryIcon.TRAIN -> CategoryIconVectors.Train
        CategoryIcon.DIRECTIONS_BUS -> CategoryIconVectors.DirectionsBus
        CategoryIcon.LOCAL_GAS_STATION -> CategoryIconVectors.LocalGasStation
        CategoryIcon.CAR_REPAIR -> CategoryIconVectors.CarRepair
        CategoryIcon.HOTEL -> CategoryIconVectors.Hotel
        CategoryIcon.BEACH_ACCESS -> CategoryIconVectors.BeachAccess
        CategoryIcon.ACCOUNT_BALANCE -> CategoryIconVectors.AccountBalance
        CategoryIcon.ACCOUNT_BALANCE_WALLET -> CategoryIconVectors.AccountBalanceWallet
        CategoryIcon.CREDIT_CARD -> CategoryIconVectors.CreditCard
        CategoryIcon.PAYMENTS -> CategoryIconVectors.Payments
        CategoryIcon.SAVINGS -> CategoryIconVectors.Savings
        CategoryIcon.RECEIPT_LONG -> CategoryIconVectors.ReceiptLong
        CategoryIcon.TRENDING_UP -> CategoryIconVectors.TrendingUp
        CategoryIcon.SCHOOL -> CategoryIconVectors.School
        CategoryIcon.MENU_BOOK -> CategoryIconVectors.MenuBook
        CategoryIcon.LOCAL_LIBRARY -> CategoryIconVectors.LocalLibrary
        CategoryIcon.SCIENCE -> CategoryIconVectors.Science
        CategoryIcon.CALCULATE -> CategoryIconVectors.Calculate
        CategoryIcon.TRANSLATE -> CategoryIconVectors.Translate
        CategoryIcon.PSYCHOLOGY -> CategoryIconVectors.Psychology
        CategoryIcon.MUSIC_NOTE -> CategoryIconVectors.MusicNote
        CategoryIcon.HEADPHONES -> CategoryIconVectors.Headphones
        CategoryIcon.SPORTS_ESPORTS -> CategoryIconVectors.SportsEsports
        CategoryIcon.PHOTO_CAMERA -> CategoryIconVectors.PhotoCamera
        CategoryIcon.MOVIE -> CategoryIconVectors.Movie
        CategoryIcon.PALETTE -> CategoryIconVectors.Palette
        CategoryIcon.THEATER_COMEDY -> CategoryIconVectors.TheaterComedy
        CategoryIcon.PIANO -> CategoryIconVectors.Piano
        CategoryIcon.HIKING -> CategoryIconVectors.Hiking
        CategoryIcon.PERSON -> CategoryIconVectors.Person
        CategoryIcon.FAMILY_RESTROOM -> CategoryIconVectors.FamilyRestroom
        CategoryIcon.CHILD_CARE -> CategoryIconVectors.ChildCare
        CategoryIcon.ELDERLY -> CategoryIconVectors.Elderly
        CategoryIcon.FAVORITE -> CategoryIconVectors.Favorite
        CategoryIcon.CELEBRATION -> CategoryIconVectors.Celebration
        CategoryIcon.CAKE -> CategoryIconVectors.Cake
        CategoryIcon.CARD_GIFTCARD -> CategoryIconVectors.CardGiftcard
        CategoryIcon.PETS -> CategoryIconVectors.Pets
        CategoryIcon.PARK -> CategoryIconVectors.Park
        CategoryIcon.NATURE -> CategoryIconVectors.Nature
        CategoryIcon.LOCAL_FLORIST -> CategoryIconVectors.LocalFlorist
        CategoryIcon.WB_SUNNY -> CategoryIconVectors.WbSunny
        CategoryIcon.TERRAIN -> CategoryIconVectors.Terrain
        CategoryIcon.COMPUTER -> CategoryIconVectors.Computer
        CategoryIcon.SMARTPHONE -> CategoryIconVectors.Smartphone
        CategoryIcon.CODE -> CategoryIconVectors.Code
        CategoryIcon.WIFI -> CategoryIconVectors.Wifi
        CategoryIcon.PRINT -> CategoryIconVectors.Print
        CategoryIcon.WATCH -> CategoryIconVectors.Watch
        CategoryIcon.STAR -> CategoryIconVectors.Star
        CategoryIcon.BOOKMARK -> CategoryIconVectors.Bookmark
        CategoryIcon.PUSH_PIN -> CategoryIconVectors.PushPin
        CategoryIcon.EMOJI_EVENTS -> CategoryIconVectors.EmojiEvents
        CategoryIcon.FLAG -> CategoryIconVectors.Flag
        CategoryIcon.BOLT -> CategoryIconVectors.Bolt
        CategoryIcon.TRACK_CHANGES -> CategoryIconVectors.TrackChanges
        CategoryIcon.ALARM -> CategoryIconVectors.Alarm
        CategoryIcon.PUBLIC -> CategoryIconVectors.Public
    }
}

/** A 24 dp Material icon from one or more SVG paths; `Icon` tints it with the content colour. */
internal fun materialIcon(name: String, vararg pathData: String, autoMirror: Boolean = false): ImageVector =
    ImageVector.Builder(
        name = name,
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
        autoMirror = autoMirror,
    )
        .apply { pathData.forEach { addPath(pathData = addPathNodes(it), fill = SolidColor(Color.Black)) } }
        .build()

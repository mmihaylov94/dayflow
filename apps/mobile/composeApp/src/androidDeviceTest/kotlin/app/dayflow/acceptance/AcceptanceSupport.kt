package app.dayflow.acceptance

import android.app.Activity
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.ext.junit.rules.ActivityScenarioRule
import androidx.test.platform.app.InstrumentationRegistry
import app.dayflow.App
import app.dayflow.account.AccountController
import app.dayflow.planner.AndroidTaskDateFormat
import app.dayflow.planner.AndroidWeekRangeFormat
import app.dayflow.planner.PlannerTestTags
import app.dayflow.planner.PlannerText
import app.dayflow.sync.conflict.ConflictResolver
import app.dayflow.task.Category
import app.dayflow.task.WeekStart
import app.dayflow.task.isoWeekNumber
import app.dayflow.testing.FakeCategoryOperations
import app.dayflow.testing.FakeEditorDraftStore
import app.dayflow.testing.FakeGoalOperations
import app.dayflow.testing.FakeListOperations
import app.dayflow.testing.FakePlannerPreferences
import app.dayflow.testing.FakeTaskOperations
import app.dayflow.testing.FakeTaskSearch
import kotlin.math.abs
import kotlin.math.max
import kotlin.time.Clock
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.todayIn
import org.junit.rules.TestRule
import org.junit.runner.Description
import org.junit.runners.model.Statement

/** Logcat tag for harness output: `adb logcat -d -s DayflowAcceptance`. */
const val ACCEPTANCE_TAG = "DayflowAcceptance"

/** Outside the test package, so screenshots survive uninstalling the test APK. */
const val SCREENSHOT_DIR = "/sdcard/Download/dayflow-acceptance"

private const val POLL_INTERVAL_MS = 100L

/**
 * Hosts the real root composable, ViewModel and screens around [fake], with Android's back handling as in MainActivity.
 * Setting up [fake] before this call is safe; afterwards, use [onFake]. [categories] (the default catalog, kept in step
 * with [fake]), [preferences], [search] (over [fake]) and [goals] (over [fake]) can be passed in to set them up or
 * inspect them. Without [accounts], Profile has no account card, as in the everyday
 * app, and without [conflicts] nothing opens their pages.
 */
fun AndroidComposeTestRule<*, AcceptanceHostActivity>.startApp(
    fake: FakeTaskOperations,
    categories: FakeCategoryOperations = FakeCategoryOperations(tasks = fake),
    preferences: FakePlannerPreferences = FakePlannerPreferences(),
    search: FakeTaskSearch = FakeTaskSearch(fake),
    goals: FakeGoalOperations = FakeGoalOperations(tasks = fake),
    accounts: AccountController? = null,
    conflicts: ConflictResolver? = null,
) {
    logTargetSdk()
    setContent { AcceptanceApp(fake, categories, preferences, search, goals, accounts, conflicts) }
}

/**
 * Recreates the activity as a rotation does: its view models stay, its views and windows (dialogs too) go. The rule
 * sets content only once, so the app is set again on the new activity, over the same operations as [startApp] got;
 * pass the same ones. What shows afterwards comes only from the kept view models (and saved state). [recreate] is what
 * makes the activity again, for example [rotateToLandscape].
 */
fun AndroidComposeTestRule<ActivityScenarioRule<AcceptanceHostActivity>, AcceptanceHostActivity>.recreateApp(
    fake: FakeTaskOperations,
    categories: FakeCategoryOperations = FakeCategoryOperations(tasks = fake),
    preferences: FakePlannerPreferences = FakePlannerPreferences(),
    search: FakeTaskSearch = FakeTaskSearch(fake),
    goals: FakeGoalOperations = FakeGoalOperations(tasks = fake),
    accounts: AccountController? = null,
    conflicts: ConflictResolver? = null,
    recreate: () -> Unit = { activityRule.scenario.recreate() },
) {
    recreate()
    activityRule.scenario.onActivity { activity ->
        activity.setContent { AcceptanceApp(fake, categories, preferences, search, goals, accounts, conflicts) }
    }
    waitForIdle()
}

@Composable
private fun AcceptanceApp(
    fake: FakeTaskOperations,
    categories: FakeCategoryOperations,
    preferences: FakePlannerPreferences,
    search: FakeTaskSearch,
    goals: FakeGoalOperations,
    accounts: AccountController?,
    conflicts: ConflictResolver?,
) {
    App(
        tasks = fake,
        lists = FakeListOperations(tasks = fake),
        drafts = FakeEditorDraftStore(),
        categories = categories,
        preferences = preferences,
        search = search,
        goals = goals,
        backHandler = { enabled, onBack -> BackHandler(enabled, onBack) },
        accounts = accounts,
        conflicts = conflicts,
    )
}

/** Reads or changes [fake] on the main thread once Compose is idle; the fake is not thread-safe. */
fun <T> AndroidComposeTestRule<*, *>.onFake(fake: FakeTaskOperations, block: FakeTaskOperations.() -> T): T =
    runOnIdle { fake.block() }

/** The week App opens on: like App, it uses the device clock and time zone. */
fun currentWeek(): WeekStart = WeekStart.current(Clock.System, TimeZone.currentSystemDefault())

/** The date App treats as today: like App, it uses the device clock and time zone. */
fun deviceToday(): LocalDate = Clock.System.todayIn(TimeZone.currentSystemDefault())

/**
 * The accessible name of [week]'s row in the week picker, in the activity's locale: "Week {n}, {spoken range}", and
 * ", today is {full date}" on the week that holds [today].
 */
fun AndroidComposeTestRule<*, AcceptanceHostActivity>.weekRowName(week: WeekStart, today: LocalDate = deviceToday()): String {
    val locale = activity.resources.configuration.locales[0]
    return PlannerText.weekRowLabel(
        weekNumber = isoWeekNumber(week),
        spokenRange = AndroidWeekRangeFormat(locale).describe(week),
        today = if (today in week.date..week.endDate) AndroidTaskDateFormat(locale).fullDate(today) else null,
    )
}

/** The test APK's targetSdk, logged so the evidence records it. */
fun logTargetSdk(): Int {
    val targetSdk = InstrumentationRegistry.getInstrumentation().context.applicationInfo.targetSdkVersion
    Log.i(ACCEPTANCE_TAG, "test APK targetSdk=$targetSdk")
    return targetSdk
}

/** Saves a full-display PNG (system bars and IME included) to [SCREENSHOT_DIR]/[name].png; returns when it is written. */
fun captureScreen(name: String) {
    require(Regex("[A-Za-z0-9._-]+").matches(name)) { "Screenshot name must be a plain file name: $name" }
    shell("mkdir -p $SCREENSHOT_DIR")
    val path = "$SCREENSHOT_DIR/$name.png"
    shell("screencap -p $path")
    Log.i(ACCEPTANCE_TAG, "screenshot $path")
}

/** Whether the soft keyboard is showing, from the root window insets. */
fun Activity.imeVisible(): Boolean = rootInsets { it.isVisible(WindowInsetsCompat.Type.ime()) }

/** The IME's top edge in window pixels; the window bottom when the keyboard is hidden. */
fun Activity.imeTopPx(): Int = rootInsets { insets ->
    window.decorView.height - insets.getInsets(WindowInsetsCompat.Type.ime()).bottom
}

/**
 * The lowest window pixel that content such as the pinned Cancel and Save row may reach: the window height minus the
 * larger of the keyboard's and the navigation bar's bottom insets. With the keyboard shown this is the keyboard top;
 * with it hidden, the top of the navigation bar (gesture handle).
 */
fun Activity.bottomLimitPx(): Int = rootInsets { insets ->
    val ime = insets.getInsets(WindowInsetsCompat.Type.ime()).bottom
    val navigation = insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom
    window.decorView.height - max(ime, navigation)
}

/**
 * Waits up to [timeoutMs] for the keyboard to report hidden. Returns whether it did and logs the outcome; it does not
 * fail, so the caller records the state either way. Follow with [awaitImeSettled] before measuring.
 */
fun Activity.awaitImeHidden(timeoutMs: Long = 4_000): Boolean {
    val start = SystemClock.uptimeMillis()
    while (imeVisible()) {
        if (SystemClock.uptimeMillis() - start > timeoutMs) {
            Log.i(ACCEPTANCE_TAG, "IME still visible after $timeoutMs ms")
            return false
        }
        SystemClock.sleep(POLL_INTERVAL_MS)
    }
    Log.i(ACCEPTANCE_TAG, "IME hidden after ${SystemClock.uptimeMillis() - start} ms")
    return true
}

/** The system bars' and display cutout's insets in pixels: content outside them is drawn under a bar or the cutout. */
fun Activity.safeDrawingInsetsPx(): Insets =
    rootInsets { it.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()) }

/** The status bar's bottom edge in window pixels. */
fun Activity.statusBarBottomPx(): Int = rootInsets { it.getInsets(WindowInsetsCompat.Type.statusBars()).top }

/** Waits up to [timeoutMs] for the keyboard to show; fails otherwise. Follow with [awaitImeSettled] before measuring. */
fun Activity.awaitImeVisible(timeoutMs: Long = 5_000) {
    val start = SystemClock.uptimeMillis()
    while (!imeVisible()) {
        if (SystemClock.uptimeMillis() - start > timeoutMs) {
            throw AssertionError("IME did not become visible within $timeoutMs ms")
        }
        SystemClock.sleep(POLL_INTERVAL_MS)
    }
    Log.i(ACCEPTANCE_TAG, "IME visible after ${SystemClock.uptimeMillis() - start} ms")
}

/**
 * Waits until [imeTopPx] has not changed for [stableMs] (the show or hide animation has finished) and returns it.
 * Fails after [timeoutMs]. Call the rule's `waitForIdle()` afterwards so Compose has laid out for the final inset.
 */
fun Activity.awaitImeSettled(stableMs: Long = 500, timeoutMs: Long = 5_000): Int {
    val start = SystemClock.uptimeMillis()
    var last = imeTopPx()
    var stableSince = start
    while (true) {
        SystemClock.sleep(POLL_INTERVAL_MS)
        val now = SystemClock.uptimeMillis()
        val top = imeTopPx()
        if (top != last) {
            last = top
            stableSince = now
        } else if (now - stableSince >= stableMs) {
            Log.i(ACCEPTANCE_TAG, "IME settled: top=$top px, visible=${imeVisible()}")
            return top
        }
        if (now - start > timeoutMs) throw AssertionError("IME inset did not settle within $timeoutMs ms (last top=$last)")
    }
}

/**
 * Asserts that the node is drawn whole: no ancestor clips it, its top is at or below [minTopPx] and its bottom at or
 * above [maxBottomPx] (window pixels). Logs the bounds either way.
 */
fun SemanticsNodeInteraction.assertCompletelyVisible(minTopPx: Int, maxBottomPx: Int, name: String = "node") {
    val (clipped, unclipped) = bounds()
    logBounds(name, clipped, unclipped)
    val whole = clipped.width > 0f && clipped.height > 0f &&
        abs(clipped.left - unclipped.left) < 1f && abs(clipped.top - unclipped.top) < 1f &&
        abs(clipped.right - unclipped.right) < 1f && abs(clipped.bottom - unclipped.bottom) < 1f
    if (!whole || clipped.top < minTopPx || clipped.bottom > maxBottomPx) {
        throw AssertionError(
            "$name is not completely visible within [$minTopPx, $maxBottomPx] px: clipped=$clipped unclipped=$unclipped",
        )
    }
}

/**
 * Taps the centre of the node's visible bounds with `input tap`, so the system routes it like a finger: a window on
 * top (such as the IME) receives it instead. Call the rule's `waitForIdle()` before checking the effect.
 */
fun SemanticsNodeInteraction.realTap() {
    val node = fetchSemanticsNode("realTap")
    val windowToScreen = node.positionOnScreen - node.positionInWindow
    val centre = node.boundsInWindow.center + windowToScreen
    val x = centre.x.toInt()
    val y = centre.y.toInt()
    Log.i(ACCEPTANCE_TAG, "input tap $x $y")
    shell("input tap $x $y")
}

/**
 * Taps the screen at ([x], [y]) pixels with `input tap`, routed like a finger to the topmost window there; for example
 * outside a dialog's box, which the dialog takes as a tap outside. Call the rule's `waitForIdle()` afterwards.
 */
fun tapScreenAt(x: Float, y: Float) {
    Log.i(ACCEPTANCE_TAG, "input tap ${x.toInt()} ${y.toInt()}")
    shell("input tap ${x.toInt()} ${y.toInt()}")
}

/**
 * Asserts that the node's touch target (the area that receives taps, which Material components enlarge beyond their
 * drawn size) is at least [minDp] dp wide and high at [density] pixels per dp.
 */
fun SemanticsNodeInteraction.assertTouchTargetIsAtLeast(minDp: Float, density: Float) {
    val touch = fetchSemanticsNode("assertTouchTargetIsAtLeast").touchBoundsInRoot
    val width = touch.width / density
    val height = touch.height / density
    Log.i(ACCEPTANCE_TAG, "touch target $width x $height dp")
    if (width < minDp - 0.5f || height < minDp - 0.5f) {
        throw AssertionError("Touch target is $width x $height dp, expected at least $minDp dp each way")
    }
}

/** The node's full (unclipped) bounds in window pixels, also when it is scrolled out of view. */
fun SemanticsNodeInteraction.windowBounds(): Rect = bounds().second

/** The node's bounds in window pixels clipped by its ancestors; empty when it is scrolled fully out of view. */
fun SemanticsNodeInteraction.clippedBounds(): Rect = bounds().first

/**
 * Logs, without asserting, where an editor failure banner and its Retry are before anything scrolls them into view:
 * both nodes' clipped and unclipped window bounds, and the form viewport's top (the bottom of the pinned top bar, or
 * the status bar if that is lower). [bannerText] is the banner's message; [screenTitle] the editor top bar's title.
 */
fun ComposeTestRule.logBannerBeforeScroll(name: String, bannerText: String, screenTitle: String, activity: Activity) {
    // The keyboard may still be animating (and a cursor scroll with it), which moves the banner; measure once settled.
    val imeTop = activity.awaitImeSettled()
    waitForIdle()
    Log.i(ACCEPTANCE_TAG, "$name IME settled before the banner measurement: top=$imeTop visible=${activity.imeVisible()}")
    val back = onNodeWithContentDescription(PlannerText.BACK).windowBounds()
    val title = onNodeWithText(screenTitle).windowBounds()
    val barBottom = max(max(back.bottom, title.bottom), activity.statusBarBottomPx().toFloat())
    val retry = onNodeWithText(PlannerText.RETRY)
    val banner = onNodeWithText(bannerText)
    val retryClipped = retry.clippedBounds()
    val retryWindow = retry.windowBounds()
    Log.i(ACCEPTANCE_TAG, "$name banner text clipped=${banner.clippedBounds()} window=${banner.windowBounds()}")
    Log.i(ACCEPTANCE_TAG, "$name Retry clipped=$retryClipped window=$retryWindow")
    // The Retry is cut at the viewport's top edge when it is partly scrolled out, so its clipped top is the exact edge;
    // otherwise the top bar's own bounds (a lower bound of the edge) are all that can be read.
    val viewportTop = if (retryClipped.height > 0f && retryClipped.top > retryWindow.top + 0.5f) {
        max(barBottom, retryClipped.top)
    } else {
        barBottom
    }
    Log.i(
        ACCEPTANCE_TAG,
        "$name form viewport top=$viewportTop (top bar bottom=$barBottom); Retry window=[${retryWindow.top},${retryWindow.bottom}] " +
            "visible=${retryClipped.height} of ${retryWindow.height} px",
    )
}

/** Waits until a node with exactly [text] exists (merged tree unless [unmerged]); fails after [timeoutMs]. */
fun ComposeTestRule.awaitText(text: String, unmerged: Boolean = false, timeoutMs: Long = 10_000) {
    waitUntil(timeoutMs) { onAllNodesWithText(text, useUnmergedTree = unmerged).fetchSemanticsNodes().isNotEmpty() }
}

/** Waits until no node with exactly [text] exists; fails after [timeoutMs]. */
fun ComposeTestRule.awaitNoText(text: String, unmerged: Boolean = false, timeoutMs: Long = 10_000) {
    waitUntil(timeoutMs) { onAllNodesWithText(text, useUnmergedTree = unmerged).fetchSemanticsNodes().isEmpty() }
}

/** An editor field, found by the hint text its semantics carry ("Title", "Category" or "Notes (optional)"). */
fun ComposeTestRule.editorField(hint: String): SemanticsNodeInteraction =
    onNode(SemanticsMatcher.expectValue(SemanticsProperties.HintText, hint))

/** Waits until the editor field with [hint] has focus; fails after [timeoutMs]. */
fun ComposeTestRule.awaitFieldFocus(hint: String, timeoutMs: Long = 10_000) {
    waitUntil(timeoutMs) {
        onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.HintText, hint) and isFocused())
            .fetchSemanticsNodes().isNotEmpty()
    }
}

/** The text currently in an editor field. */
fun SemanticsNodeInteraction.editableText(): String =
    fetchSemanticsNode("editableText").config[SemanticsProperties.EditableText].text

/** Add task button, then [category] in the chooser: opens a new-task editor for it. */
fun ComposeTestRule.openNewTaskEditor(category: Category) {
    onNodeWithContentDescription(PlannerText.ADD_TASK).performClick()
    awaitText(PlannerText.CHOOSE_CATEGORY)
    onNodeWithText(category.name).performClick()
    awaitText(PlannerText.NEW_TASK)
    waitForIdle()
}

/**
 * Opens [title]'s details page from its row, then its editor through the pinned "Edit task" button (slice B2: a row tap
 * opens the details page, AC-TF13).
 */
fun ComposeTestRule.openEditorFromRow(title: String) {
    onAllNodesWithText(title).onFirst().performScrollTo().performClick()
    awaitText(PlannerText.TASK_DETAILS)
    onNode(hasText(PlannerText.EDIT_TASK) and hasClickAction()).performClick()
    awaitText(PlannerText.SAVE)
    waitForIdle()
}

/**
 * Opens the editor's More section (Week, Due date, Repeat, Reminder, Goal, Delete task), collapsed by default.
 *
 * The keyboard race (D023, E-1): a new editor focuses Title and asks for the keyboard, which can come up only after More
 * has been scrolled into view. The keyboard then shrinks the form's viewport, so the More row is clipped (its visible
 * bounds become empty or move under the keyboard) and the injected click lands outside it: More stays collapsed and the
 * next `performScrollTo` on a More control finds no node. This was measured on this branch and on main (43592b4) with
 * the same signature. So the keyboard is first let settle, and the click is checked against More's spoken state: when a
 * click on a collapsed More left it collapsed, it missed, and it is repeated (at most [MORE_ATTEMPTS] clicks in all;
 * then this fails with the state). A click that reached the row is never repeated, so More is never toggled back, and a
 * call on an already expanded More still makes exactly one click, as before.
 */
fun ComposeTestRule.expandMore() {
    val activity = (this as? AndroidComposeTestRule<*, *>)?.activity
    val before = moreState()
    for (attempt in 1..MORE_ATTEMPTS) {
        activity?.awaitImeSettled(stableMs = 300)
        waitForIdle()
        onNodeWithText(PlannerText.MORE).performScrollTo().performClick()
        waitForIdle()
        val after = moreState()
        if (before != PlannerText.COLLAPSED || after != PlannerText.COLLAPSED) return
        Log.i(ACCEPTANCE_TAG, "expandMore: click $attempt missed the More row (still $after; IME visible=${activity?.imeVisible()})")
    }
    throw AssertionError("More stayed ${moreState()} after $MORE_ATTEMPTS clicks")
}

/** How many clicks [expandMore] makes at most on a collapsed More whose row the keyboard clipped. */
private const val MORE_ATTEMPTS = 3

/** The editor More row's spoken state: "Expanded" or "Collapsed". */
private fun ComposeTestRule.moreState(): String? =
    onNodeWithText(PlannerText.MORE).fetchSemanticsNode("More").config.getOrNull(SemanticsProperties.StateDescription)

/**
 * In the open Dayflow date calendar: steps months with the next-month arrow (the previous-month arrow when [forward] is
 * false) until [date]'s day button exists, then taps it. Fails after 36 steps. The caller then presses the confirm button.
 */
fun ComposeTestRule.pickCalendarDate(date: java.time.LocalDate, forward: Boolean = true) {
    val tag = PlannerTestTags.dateDay(kotlinx.datetime.LocalDate(date.year, date.monthValue, date.dayOfMonth))
    var steps = 0
    while (onAllNodesWithTag(tag).fetchSemanticsNodes().isEmpty()) {
        check(steps++ < 36) { "the calendar never showed $date" }
        onNodeWithContentDescription(if (forward) PlannerText.NEXT_MONTH_LABEL else PlannerText.PREVIOUS_MONTH_LABEL).performClick()
        waitForIdle()
    }
    onNodeWithTag(tag).performScrollTo().performClick()
    waitForIdle()
}

/** Logs the node's clipped and unclipped window bounds in pixels under [ACCEPTANCE_TAG]. */
fun logBounds(name: String, node: SemanticsNodeInteraction) {
    val (clipped, unclipped) = node.bounds()
    logBounds(name, clipped, unclipped)
}

private fun logBounds(name: String, clipped: Rect, unclipped: Rect) {
    Log.i(ACCEPTANCE_TAG, "bounds $name clipped=$clipped unclipped=$unclipped")
}

/** Window-pixel bounds: clipped by ancestors, and the node's own full size. */
private fun SemanticsNodeInteraction.bounds(): Pair<Rect, Rect> {
    val node = fetchSemanticsNode("bounds")
    val position = node.positionInWindow
    val unclipped = Rect(position.x, position.y, position.x + node.size.width, position.y + node.size.height)
    return node.boundsInWindow to unclipped
}

private fun <T> Activity.rootInsets(read: (WindowInsetsCompat) -> T): T {
    var result: Result<T>? = null
    InstrumentationRegistry.getInstrumentation().runOnMainSync {
        result = runCatching {
            val insets = checkNotNull(ViewCompat.getRootWindowInsets(window.decorView)) { "window is not attached" }
            read(insets)
        }
    }
    return checkNotNull(result).getOrThrow()
}

/** Runs [command] as the shell user and reads its output to EOF, which waits for it to finish. */
private fun shell(command: String): String {
    val output = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command)
    return ParcelFileDescriptor.AutoCloseInputStream(output).use { it.readBytes().decodeToString() }
}

/** Runs the test method's activity in the locale [tag] (a BCP 47 tag such as "en-GB"); see [ForcedLocaleRule]. */
@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.RUNTIME)
annotation class ForcedLocale(val tag: String)

/**
 * Sets [AcceptanceHostActivity.forcedLocaleTag] from the test method's [ForcedLocale] before the compose rule launches
 * the activity, and clears it afterwards so the other harness tests keep the device locale. Declare it with a lower
 * `order` than the compose rule: `@get:Rule(order = 0)` here, the compose rule at `order = 1`.
 */
class ForcedLocaleRule : TestRule {
    override fun apply(base: Statement, description: Description): Statement = object : Statement() {
        override fun evaluate() {
            AcceptanceHostActivity.forcedLocaleTag = description.getAnnotation(ForcedLocale::class.java)?.tag
            try {
                base.evaluate()
            } finally {
                AcceptanceHostActivity.forcedLocaleTag = null
            }
        }
    }
}

/**
 * Runs the test method's activity as on a phone [widthDp] dp wide with the system font scale at [fontScale] (1.0 is the
 * default, 2.0 the largest "Font size"); see [ForcedDisplayRule]. The window keeps the emulator's pixel size: only the
 * density the activity reports changes, so layout sees [widthDp] dp, and dialogs and sheets opened from the activity
 * inherit it. The system settings are not touched.
 */
@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.RUNTIME)
annotation class ForcedDisplay(val widthDp: Int, val fontScale: Float)

/**
 * Sets [AcceptanceHostActivity.forcedDisplay] from the test method's [ForcedDisplay] before the compose rule launches
 * the activity, and clears it afterwards. Declare it with a lower `order` than the compose rule: `@get:Rule(order = 0)`
 * here, the compose rule at `order = 1`.
 */
class ForcedDisplayRule : TestRule {
    override fun apply(base: Statement, description: Description): Statement = object : Statement() {
        override fun evaluate() {
            AcceptanceHostActivity.forcedDisplay = description.getAnnotation(ForcedDisplay::class.java)
            try {
                base.evaluate()
            } finally {
                AcceptanceHostActivity.forcedDisplay = null
            }
        }
    }
}

/** Rotates the activity and waits until it is there again. Under [ForcedDisplay] the wide side gets the dp width then. */
fun AndroidComposeTestRule<*, AcceptanceHostActivity>.rotateToLandscape() {
    // UiAutomation remembers a locked rotation when it connects, and locks the display to it again when the run ends. Connected
    // only after the turn, it would leave the emulator in landscape for the next run.
    checkNotNull(InstrumentationRegistry.getInstrumentation().uiAutomation) { "UiAutomation did not connect" }
    runOnUiThread { activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
    val end = SystemClock.uptimeMillis() + 10_000
    while (activity.resources.configuration.orientation != Configuration.ORIENTATION_LANDSCAPE) {
        check(SystemClock.uptimeMillis() < end) { "The activity did not rotate" }
        SystemClock.sleep(100)
    }
}

/** The system Back (also reaches a popup or dialog window, unlike the activity's dispatcher), then waits for idle. */
fun ComposeTestRule.pressSystemBack() {
    val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
    val now = SystemClock.uptimeMillis()
    for (action in intArrayOf(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.ACTION_UP)) {
        automation.injectInputEvent(android.view.KeyEvent(now, now, action, android.view.KeyEvent.KEYCODE_BACK, 0), true)
    }
    SystemClock.sleep(600)
    waitForIdle()
}

/** The window-coordinates semantics custom-action labels of this node. */
fun SemanticsNodeInteraction.customActionLabels(): List<String> =
    fetchSemanticsNode("customActions").config
        .getOrNull(SemanticsActions.CustomActions).orEmpty().map { it.label }

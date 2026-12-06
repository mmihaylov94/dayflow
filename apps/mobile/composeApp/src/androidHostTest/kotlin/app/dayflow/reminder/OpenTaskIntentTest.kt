package app.dayflow.reminder

import app.dayflow.task.TaskId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** C-6: the open-task link is handled only for a fresh launch that did not come from Recents, and in onNewIntent. */
class OpenTaskIntentTest {
    private val id = TaskId("1b4e28ba-2fa1-41d2-883f-0016d3cca427")
    private val link = "dayflow://task/1b4e28ba-2fa1-41d2-883f-0016d3cca427"

    @Test
    fun aFreshLaunchFromTheNotificationOpensTheTask() {
        assertEquals(link, openTaskUri(id))
        assertEquals(id, openTaskIdFrom(link, savedStateIsNull = true, launchedFromHistory = false))
    }

    @Test
    fun aRecreatedActivityOrARelaunchFromRecentsDoesNotOpenItAgain() {
        assertNull(openTaskIdFrom(link, savedStateIsNull = false, launchedFromHistory = false))
        assertNull(openTaskIdFrom(link, savedStateIsNull = true, launchedFromHistory = true))
        assertNull(openTaskIdFrom(link, savedStateIsNull = false, launchedFromHistory = true))
    }

    @Test
    fun anythingButAnOpenTaskLinkIsIgnored() {
        listOf(
            null,
            "",
            "dayflow://task/",
            "dayflow://task",
            "dayflow://week/$id",
            "https://task/$id",
            "dayflow-reminder://task/$id",
            "dayflow://task/$id/extra",
            "dayflow://task/$id?x=1",
            "dayflow://task/../$id",
        ).forEach { data ->
            assertNull(openTaskIdFrom(data, savedStateIsNull = true, launchedFromHistory = false), "data $data")
        }
    }
}

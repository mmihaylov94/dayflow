package app.dayflow.sync.push

import app.dayflow.data.GroupKind
import app.dayflow.data.TestDatabases
import app.dayflow.data.WriteOrigin
import app.dayflow.sync.RowKey
import app.dayflow.sync.SyncEntity.TASK
import app.dayflow.sync.SyncEntity.TASK_ITEM
import app.dayflow.sync.bootstrap.BootstrapScene
import app.dayflow.sync.conflict.ConflictKind
import app.dayflow.sync.rows.SERIES
import app.dayflow.sync.rows.generatedKey
import app.dayflow.sync.rows.gone
import app.dayflow.sync.rows.json
import app.dayflow.sync.rows.key
import app.dayflow.sync.rows.live
import app.dayflow.sync.rules.text
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.JsonNull
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * M7: both devices generated the same occurrence, and the user changed its subtasks here before the first push. The
 * server answers a generated create it has with `noop` and then every subtask create of the same batch too, unseen.
 */
@RunWith(RobolectricTestRunner::class)
class SharedOccurrenceTest {
    private val databases = TestDatabases()
    private val occurrence = generatedKey(TASK, 1)
    private val neck = generatedKey(TASK_ITEM, 2)
    private val back = generatedKey(TASK_ITEM, 3)
    private val added = key(TASK_ITEM, 201)
    private val slot = arrayOf<Pair<String, Any?>>(
        "series_id" to SERIES.id, "occurrence_date" to "2027-01-05", "due_date" to "2027-01-05", "content_mode" to "checklist",
    )
    private val neckValues = arrayOf<Pair<String, Any?>>("task_id" to occurrence.id, "title" to "Neck", "sort_key" to "b")
    private val backValues = arrayOf<Pair<String, Any?>>("task_id" to occurrence.id, "title" to "Back", "sort_key" to "d")

    @AfterTest
    fun tearDown() = databases.closeAndDeleteAll()

    /** The same day with the same two subtasks here, still to be sent, and in the account. */
    private suspend fun PushScene.generateOnBoth() {
        account.commit(live(occurrence, 0, *slot), live(neck, 0, *neckValues), live(back, 0, *backValues))
        account.edit(SERIES, "generated_through" to "2027-01-05")
        planner.write(WriteOrigin.GENERATED) {
            create(occurrence, *slot)
            create(neck, *neckValues)
            create(back, *backValues)
            edit(SERIES, "generated_through" to "2027-01-05")
        }
    }

    private fun shared(block: suspend PushScene.() -> Unit) = databases.push {
        generateOnBoth()
        block()
    }

    private suspend fun PushScene.add() = planner.create(added, "task_id" to occurrence.id, "title" to "Mine", "sort_key" to "f")

    private suspend fun PushScene.assertSettled(vararg columns: Triple<RowKey, String, Any?>) {
        pushAll()
        assertConverged()
        columns.forEach { (key, column, value) -> assertEquals(json(value), onServer(key, column), "$key $column") }
        assertEquals(emptyList(), entries())
        planner.assertExports()
    }

    @Test
    fun anAddedSubtaskIsCreatedWithTheNextBatch() = shared {
        add()
        val first = device.freeze()
        apply(first, answer(first))

        // The answer said nothing about it, so it is neither sent nor known.
        assertEquals("Mine", planner.value(added, "title"))
        assertNull(planner.known(added))
        val second = device.freeze()
        assertEquals(listOf(added.id), second.operations.map { it.text("id") })
        apply(second, answer(second))
        assertEquals(account.lastRevision, planner.known(added))
        assertSettled(Triple(added, "title", "Mine"), Triple(neck, "title", "Neck"))
    }

    @Test
    fun aTickReachesTheAccount() = shared {
        planner.edit(neck, "checked_at" to MORNING)
        assertSettled(Triple(neck, "checked_at", "2027-01-04T07:00:00.000Z"), Triple(back, "checked_at", null))
    }

    @Test
    fun aNewTitleReachesTheAccount() = shared {
        planner.edit(neck, "title" to "Neck and shoulders")
        assertSettled(Triple(neck, "title", "Neck and shoulders"))
    }

    @Test
    fun anotherOrderReachesTheAccount() = shared {
        planner.edit(back, "sort_key" to "a")
        assertSettled(Triple(back, "sort_key", "a"), Triple(neck, "sort_key", "b"))
    }

    @Test
    fun aDeletedSubtaskIsDeletedInTheAccount() = shared {
        planner.delete(neck)
        pushAll()
        assertTrue(isDeletedOnServer(neck))
        assertNull(planner.row(neck))
        assertSettled(Triple(back, "title", "Back"))
    }

    @Test
    fun allOfItAtOnce() = shared {
        add()
        planner.edit(neck, "checked_at" to MORNING, "title" to "Shoulders")
        planner.edit(neck, "sort_key" to "e")
        planner.delete(back)
        planner.edit(occurrence, "title" to "Stretch longer")
        assertSettled(
            Triple(added, "title", "Mine"), Triple(neck, "title", "Shoulders"), Triple(neck, "sort_key", "e"), Triple(occurrence, "title", "Stretch longer"),
        )
        assertTrue(isDeletedOnServer(back))
    }

    /** M7: by unit, from the copy as it was generated. */
    @Test
    fun aChangedCopyMergesWithWhatTheOtherDeviceMadeOfIt() = shared {
        account.edit(neck, "title" to "Theirs")
        planner.edit(neck, "checked_at" to MORNING)
        assertSettled(Triple(neck, "title", "Theirs"), Triple(neck, "checked_at", "2027-01-04T07:00:00.000Z"))
    }

    @Test
    fun theSameUnitChangedOnBothIsAConflict() = shared {
        account.edit(neck, "title" to "Theirs")
        planner.edit(neck, "title" to "Mine")
        pushAll()
        val entry = entry()
        assertEquals(ConflictKind.FIELD to neck, entry.kind to entry.key)
        assertEquals(json("Mine") to json("Theirs"), entry.local to entry.server)
        assertConverged()
    }

    /** M4: the tick is not lost, and the copy is not made again. */
    @Test
    fun aCopyDeletedElsewhereWhileItIsTickedHereIsADeletedEntry() = shared {
        account.commit(gone(neck, 0))
        planner.edit(neck, "checked_at" to MORNING)
        pushAll()
        val entry = entry()
        assertEquals(ConflictKind.DELETED to neck, entry.kind to entry.key)
        assertEquals("2027-01-04T07:00:00.000Z", entry.snapshot?.rows?.get(neck)?.text("checked_at"))
        assertNull(planner.row(neck))
        assertTrue(isDeletedOnServer(neck))
        assertConverged()
    }

    /** The other device changed the template's copy before it generated, so its occurrence never had this subtask. */
    @Test
    fun aChangedCopyTheAccountNeverHadIsCreated() = shared {
        account.rows -= neck
        planner.edit(neck, "checked_at" to MORNING)
        assertSettled(Triple(neck, "checked_at", "2027-01-04T07:00:00.000Z"))
    }

    /** The subtask next to it was changed, so the occurrence counts as touched. This copy still holds nothing of the user's. */
    @Test
    fun anUntouchedCopyFollowsTheAccount() = shared {
        account.commit(gone(back, 0))
        add()
        push()
        assertNull(planner.row(back))
        assertSettled(Triple(added, "title", "Mine"))
    }

    @Test
    fun aCopyChangedAndChangedBackFollowsTheAccount() = shared {
        account.edit(neck, "title" to "Theirs")
        planner.edit(neck, "title" to "Mine")
        planner.edit(neck, "title" to "Neck")
        assertSettled(Triple(neck, "title", "Theirs"))
    }

    // A later change of the same value in the same batch. The server has seen it, but not the create before it.

    private suspend fun PushScene.complete(vararg ticked: RowKey, at: Long = MORNING) = planner.write(intent = intent(GroupKind.COMPLETION)) {
        ticked.forEach { edit(it, "checked_at" to at, "checked_by_completion" to 1) }
        edit(occurrence, "completed_at" to at)
    }

    private suspend fun PushScene.reopen(vararg unticked: RowKey) = planner.write(intent = intent(GroupKind.COMPLETION)) {
        unticked.forEach { edit(it, "checked_at" to null, "checked_by_completion" to 0) }
        edit(occurrence, "completed_at" to null)
    }

    /** The server has the old title still, so it answers the way back with `noop`. */
    @Test
    fun aTitleSetBackAfterACompletionStaysSetBack() = shared {
        planner.edit(neck, "title" to "Shoulders")
        complete(neck, back)
        planner.edit(neck, "title" to "Neck")
        assertSettled(Triple(neck, "title", "Neck"), Triple(neck, "checked_at", "2027-01-04T07:00:00.000Z"))
        assertEquals("Neck", planner.value(neck, "title"))
    }

    /** The other device chose the same first title, so the server takes the second one at once. */
    @Test
    fun aSecondTitleIsNoConflictWithItself() = shared {
        account.edit(neck, "title" to "Shoulders")
        planner.edit(neck, "title" to "Shoulders")
        complete(neck, back)
        planner.edit(neck, "title" to "Neck and shoulders")
        assertSettled(Triple(neck, "title", "Neck and shoulders"))
    }

    /** Ticked, completed, and then unticked, which reopens the task: a group. */
    @Test
    fun aTickTakenBackWithTheTaskStaysTakenBack() = shared {
        planner.edit(neck, "checked_at" to MORNING)
        complete(back)
        reopen(neck, back)
        assertSettled(Triple(neck, "checked_at", null), Triple(back, "checked_at", null), Triple(occurrence, "completed_at", null))
        assertNull(planner.value(neck, "checked_at"))
    }

    /** Only the subtask's part of the group goes again. The rest is done, and must not undo what came after it. */
    @Test
    fun theRestOfAnAcceptedGroupIsNotSentAgain() = shared {
        planner.edit(neck, "title" to "Shoulders")
        planner.write(intent = intent(GroupKind.EDIT)) {
            edit(neck, "title" to "Neck")
            edit(occurrence, "title" to "One")
        }
        planner.edit(occurrence, "title" to "Two")
        push()
        assertEquals(setOf(neck.id), device.freeze().operations.map { it.text("id") }.toSet())
        assertSettled(Triple(neck, "title", "Neck"), Triple(occurrence, "title", "Two"))
        assertEquals("Two", planner.value(occurrence, "title"))
    }

    // Changes while the first batch is on its way.

    @Test
    fun laterChangesGoWithTheReleasedCreate() = shared {
        add()
        planner.edit(neck, "checked_at" to MORNING)
        val batch = device.freeze()
        val answer = answer(batch)
        planner.edit(added, "title" to "Mine, later")
        planner.edit(neck, "title" to "Shoulders")
        apply(batch, answer)
        assertEquals("Mine, later" to "Shoulders", planner.value(added, "title") to planner.value(neck, "title"))
        assertSettled(
            Triple(added, "title", "Mine, later"), Triple(neck, "title", "Shoulders"), Triple(neck, "checked_at", "2027-01-04T07:00:00.000Z"),
        )
    }

    @Test
    fun aSubtaskDeletedMeanwhileStaysDeleted() = shared {
        add()
        planner.edit(neck, "checked_at" to MORNING)
        val batch = device.freeze()
        val answer = answer(batch)
        planner.delete(added, neck)
        apply(batch, answer)
        assertEquals(null to null, planner.row(added) to planner.row(neck))
        pushAll()
        assertTrue(isDeletedOnServer(neck))
        assertSettled(Triple(back, "title", "Back"))
    }

    /** The other device's rows are here before the first push: the changed ones still go through their creates. */
    @Test
    fun aPullBeforeTheFirstPushChangesNothingOfThis() = shared {
        account.edit(back, "title" to "Theirs")
        add()
        planner.edit(neck, "checked_at" to MORNING)
        pull()
        assertSettled(Triple(added, "title", "Mine"), Triple(neck, "checked_at", "2027-01-04T07:00:00.000Z"), Triple(back, "title", "Theirs"))
    }

    /** The delete had not seen the other device's title (M5). */
    @Test
    fun aSubtaskDeletedMeanwhileStaysWhenTheOtherDeviceChangedIt() = shared {
        account.edit(neck, "title" to "Theirs")
        planner.edit(neck, "checked_at" to MORNING)
        val batch = device.freeze()
        val answer = answer(batch)
        planner.delete(neck)
        apply(batch, answer)
        pushAll()
        assertEquals(ConflictKind.NOTICE to CHANGED, entry().let { it.kind to it.code })
        assertEquals("Theirs", planner.value(neck, "title"))
        assertConverged()
    }

    @Test
    fun anOccurrenceDeletedMeanwhileGoesWithItsSubtasks() = shared {
        add()
        planner.edit(neck, "checked_at" to MORNING)
        val batch = device.freeze()
        val answer = answer(batch)
        planner.write(intent = deleteGroup()) {
            listOf(added, neck, back).forEach { delete(it) }
            delete(occurrence)
        }
        apply(batch, answer)
        pushAll()
        assertTrue(isDeletedOnServer(occurrence))
        assertConverged()
        assertEquals(emptyList(), entries())
    }

    // Lost answers and resets.

    /** The server repeats the answer it gave first. The account changed in between. */
    @Test
    fun aRepeatedAnswerIsTakenTheSameWay() = shared {
        add()
        planner.edit(neck, "checked_at" to MORNING)
        val batch = device.freeze()
        val answer = answer(batch)
        account.edit(neck, "title" to "Theirs")
        device.assertUnchanged(batch)
        apply(batch, answer)
        assertSettled(Triple(added, "title", "Mine"), Triple(neck, "title", "Theirs"), Triple(neck, "checked_at", "2027-01-04T07:00:00.000Z"))
    }

    @Test
    fun changesSurviveAResetAfterALostAnswer() = shared {
        add()
        planner.edit(neck, "checked_at" to MORNING)
        planner.edit(back, "sort_key" to "a")
        answer(device.freeze())
        account.generation++

        BootstrapScene(this).replay()

        assertEquals("Mine", planner.value(added, "title"))
        assertNotNull(planner.value(neck, "checked_at"))
        assertSettled(Triple(added, "title", "Mine"), Triple(neck, "checked_at", "2027-01-04T07:00:00.000Z"), Triple(back, "sort_key", "a"))
    }

    @Test
    fun changesSurviveAResetBeforeTheFirstPush() = shared {
        add()
        planner.edit(neck, "title" to "Shoulders")
        planner.delete(back)
        account.generation++
        BootstrapScene(this).replay()
        assertSettled(Triple(added, "title", "Mine"), Triple(neck, "title", "Shoulders"))
        assertTrue(isDeletedOnServer(back))
    }

    /** The create was released, and only then the account was reset. */
    @Test
    fun aReleasedCreateSurvivesAReset() = shared {
        add()
        planner.edit(neck, "checked_at" to MORNING)
        push()
        account.generation++
        BootstrapScene(this).replay()
        assertSettled(Triple(added, "title", "Mine"), Triple(neck, "checked_at", "2027-01-04T07:00:00.000Z"))
    }

    @Test
    fun aCopyDeletedElsewhereIsADeletedEntryAfterAResetToo() = shared {
        planner.edit(neck, "checked_at" to MORNING)
        answer(device.freeze())
        account.commit(gone(neck, 0))
        account.generation++
        BootstrapScene(this).replay()
        pushAll()
        assertEquals(ConflictKind.DELETED to neck, entry().let { it.kind to it.key })
        assertEquals(JsonNull, onServer(back, "checked_at"))
        assertConverged()
    }

    private companion object {
        /** 2027-01-04T07:00Z */
        const val MORNING = 1_799_046_000_000L
    }
}

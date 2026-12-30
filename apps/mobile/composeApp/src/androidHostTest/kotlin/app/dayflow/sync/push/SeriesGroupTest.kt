package app.dayflow.sync.push

import app.dayflow.data.GroupKind
import app.dayflow.data.TestDatabases
import app.dayflow.data.WriteOrigin
import app.dayflow.data.exec
import app.dayflow.sync.SyncEntity.TASK_SERIES
import app.dayflow.sync.rows.NOTES_TASK
import app.dayflow.sync.rows.SERIES
import app.dayflow.sync.rows.json
import app.dayflow.sync.rows.key
import app.dayflow.sync.rows.live
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The chain revision a series group is sent with: the newest one of the chain that the user's change had seen. */
@RunWith(RobolectricTestRunner::class)
class SeriesGroupTest {
    private val databases = TestDatabases()
    private val second = key(TASK_SERIES, 105)

    @AfterTest
    fun tearDown() = databases.closeAndDeleteAll()

    private val firstPiece = arrayOf<Pair<String, Any?>>("until_date" to "2027-02-28")
    private val secondPiece = arrayOf<Pair<String, Any?>>(
        "chain_id" to SERIES.id, "anchor_date" to "2027-03-01", "start_date" to "2027-03-01", "generated_through" to "2027-03-01",
    )

    /** The chain of [SERIES] and [second], pulled at 1200 and 1100. */
    private fun device(block: suspend PushDevice.() -> Unit) = runBlocking {
        PushDevice.open(databases).apply {
            planner.write(WriteOrigin.REMOTE) { 
                edit(SERIES, *firstPiece)
                create(second, *secondPiece)
            }
            know(SERIES, 1200)
            know(second, 1100)
            pulledTo(1200)
        }.block()
    }

    /** As the writer stores it when the group is declared. */
    private suspend fun PushDevice.split(vararg pieces: Pair<String, Long?>, isNewChain: Boolean = false) =
        planner.write(intent = intent(GroupKind.SERIES) {
            if (!isNewChain) put("chain", JsonObject(mapOf("id" to json(SERIES.id), "pieces" to JsonObject(pieces.associate { (id, revision) -> id to json(revision) }))))
        }) { edit(SERIES, "until_date" to "2027-02-01") }

    private val seen = arrayOf<Pair<String, Long?>>(SERIES.id to 1200, second.id to 1100)

    private suspend fun PushDevice.sentRevision(): JsonElement? {
        val intent = freeze().sent.single().getValue("intent").jsonObject
        assertFalse(CHAIN in intent, "only the device reads the pieces")
        return intent[CHAIN_REVISION]
    }

    @Test
    fun aKnownChainIsSentWithItsNewestRevision() = device {
        split(*seen)
        assertEquals(json(1200), sentRevision())
        reopen()
        assertEquals(json(1200), sentRevision())
        builder.release(ReleaseReason.REBATCH)
        assertEquals(json(1200), sentRevision())
    }

    @Test
    fun aNewChainHasNone() = device {
        split(isNewChain = true)
        assertEquals(json(null), sentRevision())
    }

    /** The own advance was applied at 1205, but what others wrote before it is not pulled yet. */
    @Test
    fun anOwnLaterRevisionNeedsAPullFirst() = device {
        know(SERIES, 1205)
        split(SERIES.id to 1205, second.id to 1100)
        assertEquals(FreezeOutcome.NeedsPull, builder.freezeNext(BatchLimits()))
        pulledTo(1205)
        assertEquals(json(1205), sentRevision())
    }

    @Test
    fun changesBeforeAGroupThatNeedsAPullAreSent() = device {
        planner.edit(NOTES_TASK, "title" to "A")
        know(SERIES, 1205)
        split(SERIES.id to 1205, second.id to 1100)
        val first = freeze()
        assertEquals(listOf("update 1 title @1"), first.summary)
        applied(first, 1206)
        assertEquals(FreezeOutcome.NeedsPull, builder.freezeNext(BatchLimits()))
    }

    /** Its revision is lower than the own one, so the server could not see it from the highest alone. */
    @Test
    fun aForeignChangeToAnotherPieceIsNotHidden() = device {
        know(SERIES, 1205)
        split(SERIES.id to 1205, second.id to 1100)
        planner.apply(live(second, 1203, *secondPiece, "title" to "Theirs"))
        pulledTo(1205)
        assertEquals(json(null), sentRevision())
    }

    @Test
    fun aPullOfTheSeriesBetweenTheEditAndTheFreezeIsNotHidden() = device {
        split(*seen)
        planner.apply(live(SERIES, 1300, *firstPiece, "title" to "Theirs"))
        pulledTo(1300)
        assertEquals(json(null), sentRevision())
    }

    @Test
    fun aPulledPieceTheGroupDidNotKnowIsNotHidden() = device {
        split(SERIES.id to 1200)
        assertEquals(json(null), sentRevision())
    }

    @Test
    fun aPieceThatWaitsInStagingIsNotHidden() = device {
        split(*seen)
        val row = """{"chain_id":"${SERIES.id}"}"""
        database.exec(
            "INSERT INTO sync_stage_rows (entity, id, revision, deleted, row_values) " +
                "VALUES ('task_series', '${key(TASK_SERIES, 106).id}', 1150, 0, '$row')",
        )
        assertEquals(json(null), sentRevision())
    }
}

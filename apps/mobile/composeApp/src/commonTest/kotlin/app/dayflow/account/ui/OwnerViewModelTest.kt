package app.dayflow.account.ui

import app.dayflow.sync.migration.AnswerOutcome
import app.dayflow.sync.migration.OwnerAnswer
import app.dayflow.sync.migration.FakeMigration
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

/** "Whose tasks are these?" and "These tasks belong to another account": what is asked, offered and said. */
@OptIn(ExperimentalCoroutinesApi::class)
class OwnerViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val migration = FakeMigration()

    @BeforeTest
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    /** Nothing is offered that nobody knows to exist, and the two other answers need no connection. */
    @Test
    fun theAccountsPlannerIsOfferedOnlyOnceItIsKnownToExist() = runTest(dispatcher) {
        val answers = mutableListOf<suspend () -> Boolean?>({ null }, { throw IllegalStateException("storage") }, { true })
        migration.hasData = { answers.removeAt(0)() }
        val question = OwnerViewModel(migration)
        val looking = launch { question.look() }
        runCurrent()
        assertFalse(question.accountHasData)
        advanceTimeBy(10_001)
        assertEquals(2, migration.calls.size)
        assertFalse(question.accountHasData)
        advanceTimeBy(10_001)
        assertTrue(question.accountHasData)
        assertTrue(looking.isCompleted, "it asks until there is an answer, and then no more")

        migration.hasData = { false }
        val empty = OwnerViewModel(migration)
        empty.look()
        assertFalse(empty.accountHasData)
    }

    @Test
    fun oneAnswerIsStoredAndAFailureCanBeRepeated() = runTest(dispatcher) {
        val question = OwnerViewModel(migration)
        val mayAnswer = CompletableDeferred<AnswerOutcome>()
        migration.answered = { mayAnswer.await() }
        question.answer(OwnerAnswer.ADD)
        question.answer(OwnerAnswer.ACCOUNT_ONLY)
        runCurrent()
        assertTrue(question.isAnswering)
        assertEquals(listOf("answer ADD"), migration.calls)
        mayAnswer.complete(AnswerOutcome.FAILED)
        runCurrent()
        assertEquals(false to true, question.isAnswering to question.hasFailed)

        migration.answered = { throw IllegalStateException("storage") }
        question.answer(OwnerAnswer.ACCOUNT_ONLY)
        assertFalse(question.hasFailed)
        runCurrent()
        assertTrue(question.hasFailed)
        for (outcome in listOf(AnswerOutcome.STORED, AnswerOutcome.CHANGED)) {
            migration.answered = { outcome }
            question.answer(OwnerAnswer.ACCOUNT_ONLY)
            runCurrent()
            assertEquals(false to false, question.isAnswering to question.hasFailed, "$outcome")
        }
    }

    @Test
    fun theWordsAreTheApprovedOnes() {
        assertEquals("Add them to sam@example.invalid", OwnerText.add("sam@example.invalid"))
        assertEquals("Use only sam@example.invalid's planner", OwnerText.useOnly("sam@example.invalid"))
        assertEquals("Add them to your account", OwnerText.add(null))
        assertEquals("Use only your account's planner", OwnerText.useOnly(null))
        listOf(
            OwnerText.QUESTION, OwnerText.USE_DIFFERENT, OwnerText.ONLY_ACCOUNT, OwnerText.USE_IT, OwnerText.FOREIGN, OwnerText.FOREIGN_BODY,
            OwnerText.REMOVE, OwnerText.REMOVE_TITLE, OwnerText.REMOVE_BODY, OwnerText.REMOVE_CONFIRM, OwnerText.SAVING, OwnerText.REMOVING,
            OwnerText.NOT_SAVED, OwnerText.NOT_REMOVED, OwnerText.onlyAccountBody("sam@example.invalid"), OwnerText.onlyAccountBody(null),
        ).forEach(::assertPlain)
    }
}

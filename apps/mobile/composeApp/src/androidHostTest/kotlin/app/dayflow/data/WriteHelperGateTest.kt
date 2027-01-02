package app.dayflow.data

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A source scan that keeps every planner write on one path (rev 002 section 6.2, P-75, AC-SY22): the writer connection is
 * used only by [PlannerWriter], whose `write` and `replace` check the data epoch and then open the change context, and by
 * the two named transactions of [RoomBackupStore]; every other write helper only delegates to it; no repository or store calls a DAO
 * write outside a helper's lambda (directly, or through a private function that is only called from inside one); and
 * only the start of an account binding turns capture on.
 */
class WriteHelperGateTest {
    private val mainSources = listOf(File("src/commonMain/kotlin"), File("src/androidMain/kotlin"))
    private val dataDir = File("src/commonMain/kotlin/app/dayflow/data")

    private fun code(file: File): String = file.readText().replace("\r\n", "\n")

    /** The text without comments, with string contents kept (DAO queries are read separately). */
    private fun withoutComments(text: String): String =
        text.replace(Regex("/\\*[\\s\\S]*?\\*/")) { " ".repeat(it.value.length) }
            .replace(Regex("//[^\n]*")) { " ".repeat(it.value.length) }

    private fun mainCode(): Map<String, String> = mainSources.flatMap { root -> root.walk().filter { it.extension == "kt" }.toList() }
        .associate { it.name to withoutComments(code(it)) }

    private fun data(name: String): String = withoutComments(code(File(dataDir, name)))

    private fun compact(text: String): String = text.replace(Regex("\\s+"), " ")

    /** The repositories and stores that write planner data. */
    private fun writingFiles(): List<File> =
        dataDir.listFiles { file -> file.name.endsWith("Repository.kt") || file.name in DELEGATING_STORES }.orEmpty().sortedBy { it.name }

    @Test
    fun onlyThePlannerWriterAndTheBackupStoreUseTheWriter() {
        val uses = mainCode().mapValues { (_, text) -> Regex("(?<!import androidx\\.room\\.)\\buseWriterConnection\\b").findAll(text).count() }
            .filterValues { it > 0 }
        assertEquals(mapOf("PlannerWriter.kt" to 2, "RoomBackupStore.kt" to 2), uses)
    }

    @Test
    fun theWriterChecksTheEpochAndOpensTheContextFirst() {
        val writer = compact(data("PlannerWriter.kt"))
        assertTrue(
            "database.useWriterConnection { connection -> connection.immediateTransaction { epoch.requireCurrent() context.run(origin, block) } }" in writer,
            "the epoch check is the first statement and the context the second and last",
        )
        assertTrue(
            "database.useWriterConnection { connection -> val result = connection.immediateTransaction { epoch.requireCurrent() " +
                "context.run(WriteOrigin.REPLACE, block) } epoch.advance(keepsViews) result }" in writer,
            "a replacement does the same, and advances the epoch after its commit while it still holds the writer",
        )
        assertEquals(1, Regex("epoch\\.advance\\(").findAll(writer).count(), "an ordinary write never advances the epoch")
        assertTrue("fun <R> replace(keepsViews: Boolean = false," in writer, "other data is assumed unless the caller says otherwise")
        val keeping = mainCode().filterValues { Regex("\\breplace\\(keepsViews = |\\badvance\\(keepsViews = ").containsMatchIn(it) }
        assertEquals(setOf("Bootstrapper.kt"), keeping.keys, "only a reset, a repair and the end of a merge let the screens go on")
        val bootstrapper = compact(keeping.getValue("Bootstrapper.kt"))
        assertTrue(
            "if (reason == BootstrapReason.RESTORE) return writer.replace { replaceData(session, reason, moreWaiting, cutoff, last, around) } " +
                "return writer.replace(keepsViews = keepsViews) { replaceData(" in bootstrapper &&
                "keepsViews: Boolean = reason != BootstrapReason.FIRST," in bootstrapper,
            "a restore and the account's data for the first time are other data",
        )
        val exceptions = mainCode().mapValues { (_, text) -> Regex("keepsViews = true").findAll(text).count() }.filterValues { it > 0 }
        assertEquals(mapOf("Bootstrapper.kt" to 1), exceptions)
        assertTrue(
            "if (setups.owner() != session.accountId) return commit(session, BootstrapReason.FIRST, moreWaiting) " +
                "if (unsaved.settle().isStored) try { return epoch.reportingRefused { commit(session, BootstrapReason.FIRST, moreWaiting, last = unsaved::requireSettled) } } " +
                "catch (_: UnsavedWorkException) { } val last: suspend () -> Unit = { check(setups.owner() == session.accountId) " +
                "{ \"The owner changed since the snapshot was staged\" } } " +
                "return commit(session, BootstrapReason.FIRST, moreWaiting, keepsViews = true, last = last)" in bootstrapper,
            "except where the recorded owner, and nobody else, has typed something in the open planner that cannot be stored first",
        )
        val replacing = mainCode().filterValues { Regex("\\bwriter\\.replace\\b").containsMatchIn(it) }
        assertEquals(setOf("AccountWipe.kt", "BindingCoordinator.kt", "Bootstrapper.kt"), replacing.keys, "nothing else replaces the data")
        val run = writer.substringAfter("suspend fun <R> run(").substringBefore("private object")
        val steps = listOf("dao.captureEnabled()", "dao.advanceTxSeq()", "dao.openContext(origin.id)", ".block() dao.closeContext()", "return result")
        assertEquals(steps, steps.sortedBy { run.indexOf(it).also { at -> assertTrue(at >= 0, "$run") } })
    }

    /** The two exceptions: a restore, which refuses an account's data before anything else and whose changes are a replacement, and the removal of its device-local marker. */
    @Test
    fun theBackupStoresTransactionsAreTheNamedExceptions() {
        val store = compact(data("RoomBackupStore.kt"))
        val transactions = Regex("connection\\.immediateTransaction \\{ (.{60})").findAll(store).map { it.groupValues[1] }.toList()
        assertEquals(2, transactions.size)
        assertTrue(
            "connection.immediateTransaction { if (belongsToAccount()) throw RestoreIntoAccountException() " +
                "syncContext.run(WriteOrigin.REPLACE) { dao.deleteTasks()" in store,
            "a restore refuses an account's data first: ${transactions[0]}",
        )
        assertTrue("override suspend fun belongsToAccount(): Boolean = syncDao.captureEnabled() == true" in store)
        assertTrue("connection.immediateTransaction { dao.deletePreference(PREFERENCE_PENDING_RESTORE, id.toString()) }" in store)
        assertTrue(store.indexOf("syncContext.run") > store.indexOf("suspend fun replaceAll("))
    }

    /** What a restore writes beside the synchronized rows belongs to its one replacement. */
    @Test
    fun aRestoreWritesItsSectionsInTheReplacement() {
        val callers = mainCode().filterValues { Regex("\\.writeSections\\(").containsMatchIn(it) }
        assertEquals(setOf("LocalPhase.kt"), callers.keys - "DeviceSections.kt")
        val phase = compact(callers.getValue("LocalPhase.kt"))
        val block = phase.substring(phase.indexOf("bootstrapper.commit(").let { phase.indexOf('{', it) }.let { it until matchBrace(phase, it) })
        for (write in listOf("replaceRows()", "database.writeSections(", "putPreference(", "deleteReplaceJournal()", "deleteStrayCollapsedCategories()")) {
            assertTrue(write in block, "$write belongs in the replacement: $block")
            assertEquals(phase.split(write).size, block.split(write).size, "$write is nowhere else")
        }
    }

    @Test
    fun everyWriteHelperOnlyDelegates() {
        val helpers = writingFiles().associate { file ->
            file.name to Regex("\\bfun <R> write(?:Transaction)?\\([^=]*(?:= WriteOrigin\\.USER[^=]*)?\\): R = ?([^\\n]*?\\))(?= (?:private|}|/|suspend|override|internal))")
                .findAll(compact(withoutComments(code(file))) + " }").map { it.groupValues[1] }.toList()
        }
        assertEquals(
            mapOf(
                "CategoryRepository.kt" to listOf("writer.write(block = block)"),
                "GoalRepository.kt" to listOf("writer.write(block = block)"),
                "ListRepository.kt" to listOf("writer.write(block = block)"),
                "RoomAccountBinding.kt" to emptyList(), // calls the writer itself
                "RoomEditorDraftStore.kt" to emptyList(), // calls the writer itself
                "RoomPlannerPreferences.kt" to listOf("writer.write(block = block)"),
                "TaskRepository.kt" to listOf("writer.write(origin, block)"),
            ),
            helpers,
        )
        writingFiles().forEach { file ->
            val declared = Regex("\\bfun\\s+(?:<[^>]*>\\s+)?write(?:Transaction)?\\s*\\(").findAll(withoutComments(code(file))).count()
            assertEquals(helpers.getValue(file.name).size, declared, "${file.name} declares no other write helper")
        }
    }

    @Test
    fun noRepositoryWritesOutsideAHelperLambda() {
        val writes = daoWriteMethods() + setOf("complete", "reopen", "writeTicks") // TaskCompletionWriter
        assertTrue(writes.size >= 10, "the DAO scan found the write methods: $writes")
        assertEquals(7, writingFiles().size)
        val violations = writingFiles().flatMap { file -> unguardedWrites(file.name, withoutComments(code(file)), writes) }
        assertEquals(emptyList(), violations)
    }

    /**
     * Capture is dormant until an account is bound: one statement turns it on, together with the binding, and only the fresh
     * check's own transaction runs it. One other statement touches the switch, to turn it off with the binding.
     */
    @Test
    fun onlyTheStartOfABindingTurnsCaptureOn() {
        val sources = mainCode()
        val setter = Regex("\\bSET\\b[^\"]*\\bcapture_enabled\\s*=|\\bINTO\\s+`?sync_state`?\\s*\\([^)]*capture_enabled|(?<!class )\\bSyncStateEntity\\(")
        assertEquals(setOf("BindingDao.kt"), sources.filterValues { setter.containsMatchIn(it) }.keys)

        val dao = compact(sources.getValue("BindingDao.kt"))
        assertEquals(listOf("1", "0"), Regex("\\bcapture_enabled\\s*=\\s*([^\\s,]+)").findAll(dao).map { it.groupValues[1] }.toList())
        assertTrue(
            "UPDATE sync_state SET binding_state = 'migrating', account_id = :accountId, email = :email, " +
                "installation_id = :installationId, capture_enabled = 1 WHERE id = 1 AND binding_state = 'none' \"\"\", ) " +
                "suspend fun beginBinding(" in dao,
        )
        assertTrue("SET binding_state = 'none', account_id = NULL, email = NULL, installation_id = NULL, capture_enabled = 0," in dao)

        val callers = sources.mapValues { (_, text) -> Regex("\\.beginBinding\\(").findAll(text).count() }.filterValues { it > 0 }
        assertEquals(mapOf("BindingCoordinator.kt" to 1), callers)
        val begin = compact(sources.getValue("BindingCoordinator.kt")).substringAfter("private suspend fun begin(").substringBefore("private suspend fun ")
        val steps = listOf("= writer.write(", "facts.state != BindingState.NONE ||", "prepare == null && facts.hasData -> step", "dao.beginBinding(")
        assertEquals(steps, steps.sortedBy { begin.indexOf(it).also { at -> assertTrue(at >= 0, begin) } })
    }

    /**
     * The one exception to the fresh check: a migration into the account that the data belongs to binds a device with data of its own. Its files and
     * its state are written before capture begins, because the transaction has no context for a write after that, and the
     * binding itself stays the last statement.
     */
    @Test
    fun onlyAPreparedMigrationBindsADeviceWithData() {
        val coordinator = compact(withoutComments(mainCode().getValue("BindingCoordinator.kt")))
        val begin = coordinator.substringAfter("private suspend fun begin(").substringBefore("private suspend fun ")
        val steps = listOf("step == BindingStep.FOREIGN -> step", "prepare == null && facts.hasData -> step", "prepare()", "dao.beginBinding(")
        assertEquals(steps, steps.sortedBy { begin.indexOf(it).also { at -> assertTrue(at >= 0, begin) } })
        assertTrue(Regex("dao\\.beginBinding\\([^)]*\\) == 1\\) \\{ [^}]* \\} if \\(prepare == null\\) BindingStep\\.BOOTSTRAP else BindingStep\\.MIGRATE").containsMatchIn(begin), begin)

        assertEquals(2, Regex("(?<!fun )\\bbegin\\(").findAll(coordinator).count(), "the fresh check and the migration")
        val callers = mainCode().mapValues { (_, text) -> Regex("\\.beginMigration\\(").findAll(text).count() }.filterValues { it > 0 }
        assertEquals(mapOf("Initializer.kt" to 1), callers)
    }

    /** The scan itself: a write in a helper lambda or in a private function called only from one passes; others fail. */
    @Test
    fun theScanFlagsOnlyAnUnguardedWrite() {
        val sample = """
            |class SampleRepository {
            |    override suspend fun good(id: String) = writeTransaction<Unit> { dao.insertTask(id); helper(id) }
            |
            |    override suspend fun bad(id: String) {
            |        dao.insertTask(id)
            |    }
            |
            |    private suspend fun WriteScope.helper(id: String) {
            |        dao.updateTask(id)
            |    }
            |
            |    private suspend fun WriteScope.loose(id: String) {
            |        dao.updateTask(id)
            |    }
            |
            |    private suspend fun <R> writeTransaction(block: suspend () -> R): R = block()
            |}
        """.trimMargin()
        assertEquals(
            listOf("SampleRepository.kt: bad -> dao.insertTask(", "SampleRepository.kt: loose -> dao.updateTask("),
            unguardedWrites("SampleRepository.kt", sample, setOf("insertTask", "updateTask")),
        )
    }

    /** Names of DAO methods that write: `@Insert`/`@Update`/`@Delete`/`@Upsert`, write `@Query`s, and bodies calling them. */
    private fun daoWriteMethods(): Set<String> {
        val daoFiles = dataDir.listFiles { file -> file.name.endsWith("Dao.kt") }.orEmpty()
        val names = mutableSetOf<String>()
        val bodies = mutableMapOf<String, String>()
        for (file in daoFiles) {
            val text = code(file)
            Regex("@(Insert|Update|Delete|Upsert)\\b").findAll(text).forEach { annotation ->
                Regex("\\bfun\\s+(\\w+)").find(text, annotation.range.last)?.let { names += it.groupValues[1] }
            }
            Regex("@Query\\(\\s*(\"\"\"|\")").findAll(text).forEach { query ->
                val quote = query.groupValues[1]
                val start = query.range.last + 1
                val sql = text.substring(start, text.indexOf(quote, start))
                if (sql.trim().substringBefore(' ').uppercase() in setOf("INSERT", "UPDATE", "DELETE", "REPLACE")) {
                    Regex("\\bfun\\s+(\\w+)").find(text, start)?.let { names += it.groupValues[1] }
                }
            }
            Regex("\\bfun\\s+(\\w+)\\s*\\([^)]*\\)[^{=\\n]*\\{").findAll(text).forEach { function ->
                bodies[function.groupValues[1]] = text.substring(function.range.last, matchBrace(text, function.range.last))
            }
        }
        do {
            val added = bodies.filter { (name, body) -> name !in names && names.any { Regex("\\b$it\\(").containsMatchIn(body) } }.keys
            names += added
        } while (added.isNotEmpty())
        return names
    }

    /** "File: function -> call" for every DAO write in [text] outside a write helper's lambda. */
    private fun unguardedWrites(name: String, text: String, writes: Set<String>): List<String> {
        val members = Regex("(?m)^    (?:(?:private|internal|override|public|protected)\\s+)*(?:suspend\\s+)?fun\\s+(?:<[^>]*>\\s+)?(?:\\w+\\.)?(\\w+)\\s*\\(")
            .findAll(text).toList()
        val spans = members.mapIndexed { i, match ->
            match.groupValues[1] to (match.range.first until (members.getOrNull(i + 1)?.range?.first ?: text.length))
        }

        // Helpers: write/writeTransaction, and functions taking a lambda that call a helper.
        val helpers = mutableSetOf("write", "writeTransaction")
        do {
            val added = spans.filter { (fn, span) ->
                fn !in helpers && parameters(text, span.first).contains("->") &&
                    helpers.any { Regex("(?<![.\\w])$it\\s*[<({]").containsMatchIn(text.substring(span.first, span.last + 1)) }
            }.map { it.first }
            helpers += added
        } while (added.isNotEmpty())

        val guarded = helpers.flatMap { helper ->
            lambdaCall(helper).findAll(text).map { call -> call.range.last until matchBrace(text, call.range.last) }.toList()
        }.toMutableList()

        // Private functions whose every call site (other than their own recursion) is guarded count as guarded.
        do {
            val added = spans.filter { (fn, span) ->
                guarded.none { it.first <= span.first && span.last <= it.last } && fn !in helpers &&
                    text.substring(span.first, minOf(text.length, span.first + 200)).contains("private") &&
                    Regex("(?<![.\\w])$fn\\(").findAll(text).map { it.range.first }.filter { it !in span }
                        .toList().let { sites -> sites.isNotEmpty() && sites.all { site -> guarded.any { site in it } } }
            }.map { it.second }
            guarded += added
        } while (added.isNotEmpty())

        return Regex("\\b(\\w*[dD]ao(?:\\(\\))?|completion)\\.(\\w+)\\(").findAll(text)
            .filter { it.groupValues[2] in writes && guarded.none { span -> it.range.first in span } }
            .map { call ->
                val owner = spans.lastOrNull { call.range.first in it.second }?.first ?: "?"
                "$name: $owner -> ${call.value}"
            }
            .toList()
    }

    /** A call of [helper] with a trailing lambda: optional type arguments, arguments and a label. */
    private fun lambdaCall(helper: String) =
        Regex("\\b$helper\\s*(?:<[^<>{}()]*(?:<[^<>{}()]*>[^<>{}()]*)*>)?\\s*(?:\\((?:[^()]|\\([^()]*\\))*\\))?\\s*(?:\\w+@)?\\{")

    /** The parameter list of the function declared at [start]. */
    private fun parameters(text: String, start: Int): String {
        val open = text.indexOf('(', start)
        var depth = 0
        for (i in open until text.length) {
            when (text[i]) {
                '(' -> depth++
                ')' -> if (--depth == 0) return text.substring(open, i + 1)
            }
        }
        error("unbalanced parentheses")
    }

    /** The index just after the brace closing the one at [open]. */
    private fun matchBrace(text: String, open: Int): Int {
        var depth = 0
        for (i in open until text.length) {
            when (text[i]) {
                '{' -> depth++
                '}' -> if (--depth == 0) return i + 1
            }
        }
        error("unbalanced braces")
    }

    private companion object {
        val DELEGATING_STORES = setOf("RoomPlannerPreferences.kt", "RoomEditorDraftStore.kt", "RoomAccountBinding.kt")
    }
}

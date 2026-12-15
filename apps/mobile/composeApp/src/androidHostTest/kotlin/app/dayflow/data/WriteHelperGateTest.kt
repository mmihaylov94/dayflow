package app.dayflow.data

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A source scan that keeps the data epoch check total (rev 002 section 6.2): the writer connection is used only at the
 * seven epoch-checked write helpers and in [RoomBackupStore], each helper checks the epoch first inside its
 * transaction, and no repository calls a DAO write outside a helper's lambda (directly, or through a private function
 * that is only called from inside one).
 */
class WriteHelperGateTest {
    private val mainSources = listOf(File("src/commonMain/kotlin"), File("src/androidMain/kotlin"))
    private val dataDir = File("src/commonMain/kotlin/app/dayflow/data")

    private fun code(file: File): String = file.readText().replace("\r\n", "\n")

    /** The text without comments, with string contents kept (DAO queries are read separately). */
    private fun withoutComments(text: String): String =
        text.replace(Regex("/\\*[\\s\\S]*?\\*/")) { " ".repeat(it.value.length) }
            .replace(Regex("//[^\n]*")) { " ".repeat(it.value.length) }

    @Test
    fun theWriterIsUsedOnlyAtTheEpochCheckedHelpersAndTheBackupStore() {
        val uses = mainSources.flatMap { root -> root.walk().filter { it.extension == "kt" }.toList() }
            .associate { it.name to Regex("\\buseWriterConnection\\s*\\{").findAll(withoutComments(code(it))).count() }
            .filterValues { it > 0 }

        assertEquals(
            mapOf(
                "CategoryRepository.kt" to 1,
                "GoalRepository.kt" to 1,
                "ListRepository.kt" to 1,
                "TaskRepository.kt" to 1,
                "RoomPlannerPreferences.kt" to 1,
                "RoomEditorDraftStore.kt" to 2,
                "RoomBackupStore.kt" to 2,
            ),
            uses,
        )
        val epochChecked = uses.keys - "RoomBackupStore.kt"
        assertEquals(7, epochChecked.sumOf { uses.getValue(it) }, "seven epoch-checked sites")
        for (name in epochChecked) {
            val text = withoutComments(code(File(dataDir, name)))
            val sites = Regex("useWriterConnection\\s*\\{[^{]*immediateTransaction\\s*\\{(\\s*)([^\\n;]*)").findAll(text).toList()
            assertEquals(uses.getValue(name), sites.size, "$name: every writer use opens an immediate transaction")
            sites.forEach { site ->
                assertTrue(
                    site.groupValues[2].startsWith("epoch.requireCurrent()"),
                    "$name: the transaction's first statement is the epoch check, found '${site.groupValues[2]}'",
                )
            }
        }
    }

    @Test
    fun noRepositoryWritesOutsideAHelperLambda() {
        val writes = daoWriteMethods() + setOf("complete", "reopen", "writeTicks") // TaskCompletionWriter
        assertTrue(writes.size >= 10, "the DAO scan found the write methods: $writes")
        val violations = dataDir.listFiles { file -> file.name.endsWith("Repository.kt") }.orEmpty().sortedBy { it.name }
            .flatMap { file -> unguardedWrites(file.name, withoutComments(code(file)), writes) }
        assertEquals(emptyList(), violations)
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
            |    private suspend fun helper(id: String) {
            |        dao.updateTask(id)
            |    }
            |
            |    private suspend fun <R> writeTransaction(block: suspend () -> R): R = block()
            |}
        """.trimMargin()
        assertEquals(
            listOf("SampleRepository.kt: bad -> dao.insertTask("),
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
        val members = Regex("(?m)^    (?:(?:private|internal|override|public|protected)\\s+)*(?:suspend\\s+)?fun\\s+(?:<[^>]*>\\s+)?(\\w+)\\s*\\(")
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
}

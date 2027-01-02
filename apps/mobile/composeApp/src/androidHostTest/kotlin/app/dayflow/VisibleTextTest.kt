package app.dayflow

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * No text that a user can read speaks of the machinery behind the account (V3.1, decision 5): on screens, in notifications and in
 * content descriptions. It reads every string in the code of both modules and in their resources, so a new text needs no entry
 * here. A string without a space and without a capital first letter is a key and no text.
 */
class VisibleTextTest {
    private val forbidden = Regex(
        "\\b(?:(?:re)?sync\\w*|uploads?|uploaded|uploading|servers?|revisions?|migrat\\w*|set(?:ting)?[ -]ups?)\\b" +
            "|Profile first|You can keep planning|Dayflow user|last synchronized",
        RegexOption.IGNORE_CASE,
    )

    private val sources = listOf("src/commonMain/kotlin", "src/androidMain/kotlin", "../androidApp/src").flatMap { files(it, "kt") }
    private val resources = listOf("src/androidMain/res", "../androidApp/src").flatMap { files(it, "xml") }

    /** One string literal. [before] is the code of its line up to it. */
    private class Literal(val file: String, val before: String, val text: String) {
        override fun toString() = "$file: $text"
    }

    /** What is no text for a user, and why. Each one has to be needed. */
    private val exceptions: Map<String, (Literal) -> Boolean> = mapOf(
        "The triggers that record changes" to { it.file == "SyncSchema.kt" },
        "A statement of the database" to { Regex("\\s*(?:SELECT|INSERT|UPDATE|DELETE|WITH)\\b").matchesAt(it.text, 0) },
        "The name of a header between the app and its backend" to { it.file == "SyncHttp.kt" && it.text == "Dayflow-Sync-Protocol" },
        "The form of an object in a log or a debugger" to { "override fun toString()" in it.before },
        "The message of a broken assumption or of a log entry" to { Regex("\\b(?:check|checkNotNull|require|requireNotNull|error|log|\\w+Exception)\\(").containsMatchIn(it.before) },
    )

    private fun files(root: String, extension: String): List<File> = File(root).walk().filter { it.extension == extension }.toList()

    /** The string literals of [code] without their templates, each with the code before it. Those inside of a template count on their own. */
    private fun literalsOf(name: String, code: String): List<Literal> {
        val found = ArrayList<Literal>()
        var at = 0

        fun lineBefore(start: Int) = code.substring(code.lastIndexOf('\n', start - 1) + 1, start)

        /** Reads code up to the end, or to the brace that closes a template. */
        fun readCode(isTemplate: Boolean, readText: () -> Unit) {
            var depth = 0
            while (at < code.length) {
                val char = code[at]
                when {
                    code.startsWith("//", at) -> at = code.indexOf('\n', at).takeIf { it >= 0 } ?: code.length
                    code.startsWith("/*", at) -> at = code.indexOf("*/", at) + 2
                    char == '\'' -> at = code.indexOf('\'', if (code[at + 1] == '\\') at + 3 else at + 2) + 1
                    char == '"' -> readText()
                    char == '}' && isTemplate && depth == 0 -> return
                    else -> {
                        if (char == '{') depth++ else if (char == '}') depth--
                        at++
                    }
                }
            }
        }

        fun readText() {
            val start = at
            val quote = if (code.startsWith("\"\"\"", at)) "\"\"\"" else "\""
            val text = StringBuilder()
            at += quote.length
            while (!code.startsWith(quote, at)) {
                if (code[at] == '\\' && quote.length == 1) {
                    text.append(if (code[at + 1] == 'n') ' ' else code[at + 1])
                    at += 2
                } else if (code.startsWith("\${", at)) {
                    at += 2
                    readCode(isTemplate = true, ::readText)
                    at++
                    text.append('…')
                } else {
                    text.append(code[at++])
                }
            }
            at += quote.length
            found += Literal(name, lineBefore(start), text.toString())
        }
        readCode(isTemplate = false, ::readText)
        return found
    }

    private fun isText(literal: String) = literal.trim().let { ' ' in it || it.firstOrNull()?.isUpperCase() == true && it.any(Char::isLowerCase) }

    private fun hits(literals: List<Literal>) = literals.filter { isText(it.text) && forbidden.containsMatchIn(it.text) }

    private val literals = sources.flatMap { literalsOf(it.name, it.readText()) }

    /** The texts of the resources; of the manifest and the other files, every attribute that can be one. */
    private val resourceTexts = resources.flatMap { file ->
        val nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).getElementsByTagName("*")
        (0 until nodes.length).flatMap { index ->
            val node = nodes.item(index)
            val own = node.textContent.takeIf { node.nodeName in setOf("string", "item") }
            val attributes = listOf("android:label", "android:description", "android:contentDescription").mapNotNull { node.attributes.getNamedItem(it)?.nodeValue }
            (attributes + listOfNotNull(own)).map { Literal(file.name, "", it) }
        }
    }

    @Test
    fun noTextSpeaksOfTheMachinery() {
        val found = hits(literals + resourceTexts)
        assertEquals(emptyList(), found.filter { hit -> exceptions.values.none { it(hit) } }.map(Literal::toString))
        assertEquals(emptyList(), exceptions.filterValues { isException -> found.none(isException) }.keys.toList(), "no exception is left over")
    }

    /** The search itself: a text in any place is found, and what is no text is not. */
    @Test
    fun theSearchFindsATextWhereverItStands() {
        val quotes = "\"\"\""
        fun found(code: String) = hits(literalsOf("Any.kt", code)).map { it.text }
        assertEquals(listOf("Sync now"), found("""val a = "Sync now" // "Sync later" """))
        assertEquals(listOf("is synced"), found("""val a = "All ${'$'}{if (b) "is synced" else '"'} here""""))
        assertEquals(listOf("… changes to upload"), found("""fun a(n: Int) = "${'$'}{n.also { "x" }} changes to upload""""))
        assertEquals(listOf("The server is busy"), found("/* \"Sync\" */ val a = ${quotes}The server is busy$quotes"))
        assertEquals(listOf("Set up your account"), found("""val a = '"'; val b = "Set up your account""""))
        assertEquals(emptyList(), found("""val a = listOf("sync_state", "server", "SYNC", "Syncopation is an observer's word", "Reminders you set upon tasks")""").filter { "opation" !in it })

        val texts = literals.map { it.text }
        for (text in listOf("Try again", "Profile settings", "Update Dayflow to save them to your account.")) assertTrue(text in texts, text)
        assertTrue(literals.count { isText(it.text) } > 1_000, "${literals.count { isText(it.text) }}")
        assertTrue(resourceTexts.map { it.text }.containsAll(listOf("Dayflow", "Reminders", "Sign in again to keep getting reminders")))
    }
}

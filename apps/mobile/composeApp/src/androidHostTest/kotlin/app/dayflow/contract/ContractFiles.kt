package app.dayflow.contract

import java.io.File

/**
 * The shared contract fixtures in `packages/contracts`, read from disk by host tests. The build passes the directory and
 * declares `conformance` and `examples` as test inputs (`composeApp/build.gradle.kts`).
 */
internal object ContractFiles {
    private val root = File(checkNotNull(System.getProperty("dayflow.contracts")) { "Run the tests through Gradle" })

    /** The text of `conformance/[name]`. */
    fun conformance(name: String): String = File(root, "conformance/$name").readText()

    /** The names of the files in `conformance`. */
    fun conformanceNames(): Set<String> = checkNotNull(File(root, "conformance").list()).toSet()

    /** The text of `examples/[name]`. */
    fun example(name: String): String = File(root, "examples/$name").readText()
}

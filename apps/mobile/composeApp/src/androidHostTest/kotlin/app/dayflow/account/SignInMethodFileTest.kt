package app.dayflow.account

import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlinx.coroutines.test.runTest

class SignInMethodFileTest {
    private val root = Files.createTempDirectory("sign-in-method").toFile()
    private val file = File(root, "account/sign-in-method")
    private val store = SignInMethodFile(file)

    @AfterTest
    fun tearDown() {
        root.deleteRecursively()
    }

    @Test
    fun itRemembersTheLastMethodUntilItIsForgotten() = runTest {
        assertNull(store.load())
        for (method in SignInMethod.entries) {
            store.save(method)
            assertEquals(method, SignInMethodFile(file).load(), "the next process reads it")
            assertEquals(method.id, file.readText(), "one word and nothing about the account")
        }
        store.save(null)
        assertNull(store.load())
        assertFalse(file.exists())
        store.save(null)
    }

    @Test
    fun aWordItDoesNotKnowIsNoMethod() = runTest {
        checkNotNull(file.parentFile).mkdirs()
        for (text in listOf("", "passkey", "PASSWORD")) {
            file.writeText(text)
            assertNull(store.load(), text)
        }
    }
}

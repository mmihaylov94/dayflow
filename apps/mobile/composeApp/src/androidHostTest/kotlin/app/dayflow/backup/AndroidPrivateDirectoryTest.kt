package app.dayflow.backup

import app.dayflow.data.TestDatabases
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The private files of a migration and a signed-in restore (AC-MG18). */
@RunWith(RobolectricTestRunner::class)
class AndroidPrivateDirectoryTest {
    private val root = File(TestDatabases().context.cacheDir, "private-${System.nanoTime()}")
    private var source: () -> InputStream? = { null }
    private val files = AndroidPrivateDirectory(root) { source() }
    private val document = BackupFileHandle("content://synthetic")
    private val bytes = ByteArray(200_000) { (it * 7).toByte() }

    @AfterTest
    fun tearDown() {
        root.deleteRecursively()
    }

    @Test
    fun aWrittenFileHasItsSealAndItsRanges() = runBlocking {
        assertEquals(emptyList(), files.list(), "nothing is created before the first file")
        assertTrue(files.usableBytes() > 0)
        val seal = files.write("a/file", bytes)
        assertEquals(FileSeal(Sha256BackupDigest.sha256Hex(bytes), 200_000), seal)
        assertEquals(seal, files.seal("a/file"))
        assertContentEquals(bytes, files.read("a/file", 200_000))
        assertNull(files.read("a/file", 199_999))
        assertContentEquals(bytes.copyOfRange(150_000, 200_000), files.readRange("a/file", 150_000, 60_000))
        assertNull(files.seal("a/other"))
        assertNull(files.read("a/other", 10))
        assertFailsWith<BackupIoException> { files.readRange("a/other", 0, 1) }
        File(root, "a/file").appendText("x")
        assertNotEquals(seal, files.seal("a/file"))
    }

    @Test
    fun aDirectoryIsPublishedWholeAndOnce() = runBlocking {
        files.write("a.tmp/one", bytes)
        files.write("a.tmp/two", ByteArray(3))
        files.publish("a.tmp", "a")
        assertEquals(listOf("a"), files.list())
        files.write("b.tmp/one", ByteArray(1))
        assertFailsWith<BackupIoException> { files.publish("b.tmp", "a") }
        assertContentEquals(bytes, files.read("a/one", 1_000_000), "what is published is never replaced")
        assertTrue(files.delete("a"))
        assertTrue(files.delete("a"), "nothing to delete is no failure")
        assertEquals(listOf("b.tmp"), files.list())
    }

    @Test
    fun aCopyIsCompleteOrNotThere() = runBlocking {
        source = { ByteArrayInputStream(bytes) }
        assertEquals(Sha256BackupDigest.sha256Hex(bytes), files.copyIn(document, "r/payload", 200_000).sha256)
        assertEquals(BackupIoFailure.TooLarge, assertFailsWith<BackupIoException> { files.copyIn(document, "s/payload", 199_999) }.failure)
        source = {
            object : InputStream() {
                private var left = 100_000
                override fun read(): Int = if (left-- > 0) 1 else throw IOException("synthetic")
            }
        }
        assertEquals(BackupIoFailure.Failed, assertFailsWith<BackupIoException> { files.copyIn(document, "s/payload", 200_000) }.failure)
        source = { throw SecurityException("synthetic") }
        assertFailsWith<BackupIoException> { files.copyIn(document, "s/payload", 200_000) }
        assertNull(files.seal("s/payload"))
    }

    @Test
    fun aPathStaysInside() = runBlocking<Unit> {
        listOf("../x", "a/../../x", "", "/x", "a//b", ".").forEach { path ->
            assertFailsWith<IllegalArgumentException>(path) { files.write(path, bytes) }
        }
    }
}

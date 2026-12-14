package app.dayflow.backup

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.io.InputStream
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** [AndroidBackupFileIo] through the real `ContentResolver` on temp files, and [Sha256BackupDigest]. */
@RunWith(RobolectricTestRunner::class)
class AndroidBackupFileIoTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val dir = File(context.cacheDir, "backup-io-test").apply { mkdirs() }
    private val io = AndroidBackupFileIo(context, Dispatchers.Unconfined)

    @AfterTest
    fun tearDown() {
        dir.deleteRecursively()
    }

    private fun handle(name: String) = BackupFileHandle(Uri.fromFile(File(dir, name)).toString())

    @Test
    fun writtenBytesReadBackExactly() = runBlocking<Unit> {
        val bytes = "{\"text\": \"Café ☕ 🎉\"}".encodeToByteArray()
        io.write(handle("a.json"), bytes)
        assertContentEquals(bytes, io.read(handle("a.json"), BackupFormat.MAX_FILE_BYTES))
    }

    @Test
    fun writingOverALongerFileTruncatesIt() = runBlocking<Unit> {
        File(dir, "b.json").writeText("x".repeat(1_000))
        io.write(handle("b.json"), "short".encodeToByteArray())
        assertEquals("short", File(dir, "b.json").readText())
    }

    @Test
    fun aFileOverTheLimitIsTooLarge() = runBlocking<Unit> {
        File(dir, "c.json").writeBytes(ByteArray(101))
        val error = assertFailsWith<BackupIoException> { io.read(handle("c.json"), maxBytes = 100) }
        assertEquals(BackupIoFailure.TooLarge, error.failure)
        File(dir, "c.json").writeBytes(ByteArray(100))
        assertEquals(100, io.read(handle("c.json"), maxBytes = 100).size, "exactly the limit is read")
    }

    @Test
    fun aMissingFileIsAReadFailure() = runBlocking<Unit> {
        val error = assertFailsWith<BackupIoException> { io.read(handle("missing.json"), 100) }
        assertEquals(BackupIoFailure.Failed, error.failure)
    }

    @Test
    fun anUnwritableLocationIsAWriteFailure() = runBlocking<Unit> {
        val error = assertFailsWith<BackupIoException> {
            io.write(BackupFileHandle(Uri.fromFile(File(dir, "no-such-dir/d.json")).toString()), ByteArray(1))
        }
        assertEquals(BackupIoFailure.Failed, error.failure)
    }

    @Test
    fun aProviderRuntimeExceptionIsAReadFailure() = runBlocking<Unit> {
        val uri = Uri.parse("content://app.dayflow.test.provider/backup.json")
        val failing = object : InputStream() {
            override fun read(): Int = throw IllegalStateException("provider died")
        }
        shadowOf(context.contentResolver).registerInputStream(uri, failing)
        val error = assertFailsWith<BackupIoException> { io.read(BackupFileHandle(uri.toString()), 100) }
        assertEquals(BackupIoFailure.Failed, error.failure)
        assertIs<IllegalStateException>(error.cause)
    }

    @Test
    fun sha256MatchesTheStandardTestVectors() {
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            Sha256BackupDigest.sha256Hex("abc".encodeToByteArray()),
        )
        assertEquals(
            "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
            Sha256BackupDigest.sha256Hex(ByteArray(0)),
        )
    }
}

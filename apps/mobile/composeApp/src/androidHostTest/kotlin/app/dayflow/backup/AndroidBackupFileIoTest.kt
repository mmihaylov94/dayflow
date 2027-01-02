package app.dayflow.backup

import android.content.Context
import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.io.InputStream
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.Robolectric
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

    /** The size is only a hint, so a provider that does not know it or fails is no failure. */
    @Test
    fun aSizeIsKnownOnlyFromTheProvider() = runBlocking<Unit> {
        val uri = Uri.parse("content://app.dayflow.test.sizes/backup.json")
        val provider = Robolectric.setupContentProvider(SizeProvider::class.java, "app.dayflow.test.sizes")
        provider.size = 1_234L
        assertEquals(1_234L, io.sizeOf(BackupFileHandle(uri.toString())))
        provider.size = null
        assertNull(io.sizeOf(BackupFileHandle(uri.toString())))
        provider.isBroken = true
        assertNull(io.sizeOf(BackupFileHandle(uri.toString())))
        assertNull(io.sizeOf(BackupFileHandle("content://app.dayflow.test.nobody/backup.json")))
    }

    class SizeProvider : ContentProvider() {
        var size: Long? = null
        var isBroken = false
        override fun onCreate() = true
        override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, order: String?): Cursor {
            check(!isBroken) { "synthetic" }
            return MatrixCursor(arrayOf(OpenableColumns.SIZE)).apply { addRow(arrayOf<Any?>(size)) }
        }
        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0
    }

    /** A document that the system has just made for an export that is over, or an old file that the user chose to replace. */
    @Test
    fun onlyAnEmptyDocumentIsDeleted() = runBlocking<Unit> {
        val authority = "app.dayflow.test.documents"
        val provider = Robolectric.setupContentProvider(DocumentProvider::class.java, authority)
        suspend fun discard(content: String?, canDelete: Boolean = true): DiscardedFile {
            provider.canDelete = canDelete
            provider.deleted.clear()
            val uri = Uri.parse("content://$authority/document/backup")
            shadowOf(context.contentResolver).registerInputStreamSupplier(uri) { content?.byteInputStream() ?: throw IllegalStateException("gone") }
            return io.deleteIfEmpty(BackupFileHandle(uri.toString())).also {
                assertEquals(if (it == DiscardedFile.DELETED) listOf("document/backup") else emptyList(), provider.deleted.toList())
            }
        }
        assertEquals(DiscardedFile.DELETED, discard(""))
        assertEquals(DiscardedFile.KEPT, discard("x"))
        assertEquals(DiscardedFile.EMPTY, discard("", canDelete = false))
        assertEquals(DiscardedFile.EMPTY, discard(null), "nothing is known of it, so nothing is deleted")
    }

    class DocumentProvider : ContentProvider() {
        var canDelete = true
        val deleted = ArrayList<String>()
        override fun onCreate() = true
        override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
            check(canDelete && method == "android:deleteDocument") { "synthetic" }
            deleted += checkNotNull(extras?.getParcelable("uri", Uri::class.java)?.path).trim('/')
            return Bundle()
        }
        override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, order: String?): Cursor? = null
        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0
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

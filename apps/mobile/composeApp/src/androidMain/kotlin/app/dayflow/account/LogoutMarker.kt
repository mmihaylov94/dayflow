package app.dayflow.account

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The file `noBackupFilesDir/logout-pending`: it is there from the confirmation of a logout or a deletion until nothing of
 * the account is left on this device. It says what the user agreed to lose, by counts and internal numbers only, and whether
 * the removal has begun. Only [AndroidAccountWipe] writes and removes it. Outside every backup, so it never reaches another
 * device's data.
 */
class LogoutMarker(context: Context) {
    private val directory = context.noBackupFilesDir
    private val file = File(directory, NAME)
    private val draft = File(directory, "$NAME.tmp")

    /** No default for [begun]: a text without it says nothing. */
    @Serializable
    private class Content(
        val begun: Boolean,
        val pending: Int = 0,
        val conflicts: Int = 0,
        val newestChange: Long = 0,
        val conflictIds: Set<String> = emptySet(),
        val draft: Long? = null,
        val restoreId: String? = null,
    )

    /** False also when it cannot be read: without a certain mark nothing is removed. */
    val isSet: Boolean get() = file.exists()

    /** Null without a mark. One that cannot be read proves neither that the removal has begun nor what was agreed to. */
    internal fun read(): PendingWipe? {
        if (!isSet) return null
        val content = try {
            Json.decodeFromString<Content>(file.readText())
        } catch (_: IOException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        } ?: return PendingWipe(hasBegun = false, agreed = null)
        if (content.begun) return PendingWipe(hasBegun = true, agreed = null)
        return PendingWipe(
            hasBegun = false,
            WaitingChanges(content.pending, content.conflicts, content.newestChange, content.conflictIds, content.draft, content.restoreId),
        )
    }

    /** The user agreed to lose [agreed]. A removal that has begun stays so. */
    internal fun confirm(agreed: WaitingChanges) {
        if (read()?.hasBegun == true) return
        write(Content(begun = false, agreed.pending, agreed.conflicts, agreed.newestChange, agreed.conflictIds, agreed.draft, agreed.restoreId))
    }

    /** Something is gone, or goes whatever waits. */
    internal fun begin() {
        if (read()?.hasBegun != true) write(Content(begun = true))
    }

    /** On the disk when it returns, and never half of it. */
    private fun write(content: Content) {
        FileOutputStream(draft).use {
            it.write(Json.encodeToString(content).toByteArray())
            it.fd.sync()
        }
        Files.move(draft.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        syncDirectory()
    }

    /** A mark that came back after a power loss would remove the data of whoever signed in since, so this is on the disk too. */
    internal fun clear() {
        Files.deleteIfExists(draft.toPath())
        Files.deleteIfExists(file.toPath())
        syncDirectory()
    }

    private fun syncDirectory() {
        try {
            FileChannel.open(directory.toPath(), StandardOpenOption.READ).use { it.force(true) }
        } catch (_: IOException) {
            // Not every system can; it then writes the directory a little later.
        }
    }

    companion object {
        const val NAME = "logout-pending"
    }
}

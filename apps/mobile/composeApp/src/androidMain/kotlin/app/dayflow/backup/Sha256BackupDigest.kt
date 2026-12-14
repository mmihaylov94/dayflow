package app.dayflow.backup

import java.security.MessageDigest

/** [BackupDigest] on the platform's SHA-256 (`java.security`, so it stays out of shared code). */
object Sha256BackupDigest : BackupDigest {
    override fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { byte ->
            (byte.toInt() and 0xff).toString(16).padStart(2, '0')
        }
}

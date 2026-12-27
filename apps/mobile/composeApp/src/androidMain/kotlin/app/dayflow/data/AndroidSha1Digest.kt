package app.dayflow.data

import java.security.MessageDigest

/** [Sha1Digest] on the platform's SHA-1 (`java.security`, so it stays out of shared code). */
object AndroidSha1Digest : Sha1Digest {
    override fun digest(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-1").digest(bytes)
}

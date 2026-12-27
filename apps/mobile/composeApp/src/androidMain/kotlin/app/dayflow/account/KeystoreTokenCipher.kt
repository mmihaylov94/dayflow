package app.dayflow.account

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Encrypts the stored session. [aad] is authenticated with it but not stored. */
interface TokenCipher {
    /** Throws when it cannot encrypt. */
    fun encrypt(plain: ByteArray, aad: ByteArray): ByteArray

    /**
     * Null when [blob] cannot be read any more: another key, other [aad], or changed or truncated bytes. Throws when the
     * attempt itself failed, such as Keystore's unchecked `ProviderException`; a later one may work.
     */
    fun decrypt(blob: ByteArray, aad: ByteArray): ByteArray?
}

/** The layout of an encrypted blob: a version byte, the length of the IV, the IV, then the AES-GCM text with its tag. */
internal object TokenBlob {
    private const val VERSION: Byte = 1

    fun join(iv: ByteArray, encrypted: ByteArray): ByteArray = byteArrayOf(VERSION, iv.size.toByte()) + iv + encrypted

    /** The IV and the encrypted text, or null for anything else. */
    fun split(blob: ByteArray): Pair<ByteArray, ByteArray>? {
        if (blob.size < 2 || blob[0] != VERSION) return null
        val end = 2 + blob[1]
        if (blob[1] <= 0 || blob.size <= end) return null
        return blob.copyOfRange(2, end) to blob.copyOfRange(end, blob.size)
    }
}

/**
 * [TokenCipher] with an AES-256-GCM key that Android Keystore creates and never hands out (P-69). Keystore chooses a
 * new random IV for every encryption. The key is created on the first [encrypt]; when it is lost, what it encrypted is
 * unreadable and the user signs in again.
 */
class KeystoreTokenCipher(private val alias: String) : TokenCipher {

    override fun encrypt(plain: ByteArray, aad: ByteArray): ByteArray = try {
        encrypt(key() ?: createKey(), plain, aad)
    } catch (_: GeneralSecurityException) {
        // An unusable key is replaced once. Only the session it encrypted is lost, and this call overwrites that.
        encrypt(createKey(), plain, aad)
    }

    private fun encrypt(key: SecretKey, plain: ByteArray, aad: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key)
        cipher.updateAAD(aad)
        val encrypted = cipher.doFinal(plain)
        return TokenBlob.join(cipher.iv, encrypted)
    }

    override fun decrypt(blob: ByteArray, aad: ByteArray): ByteArray? {
        val (iv, encrypted) = TokenBlob.split(blob) ?: return null
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key() ?: return null, GCMParameterSpec(TAG_BITS, iv))
            cipher.updateAAD(aad)
            cipher.doFinal(encrypted)
        } catch (_: GeneralSecurityException) {
            null
        }
    }

    private fun keyStore(): KeyStore = KeyStore.getInstance(PROVIDER).apply { load(null) }

    private fun key(): SecretKey? = keyStore().getKey(alias, null) as? SecretKey

    private fun createKey(): SecretKey {
        val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER).apply { init(spec) }.generateKey()
    }

    private companion object {
        const val PROVIDER = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val TAG_BITS = 128
    }
}

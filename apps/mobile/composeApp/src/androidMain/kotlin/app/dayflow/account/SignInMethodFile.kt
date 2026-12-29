package app.dayflow.account

import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * One word in [file], which must be outside every backup. It names no account, and the next sign-in replaces it. A logout removes
 * it with everything else in that directory.
 */
class SignInMethodFile(private val file: File) : SignInMethodStore {
    override suspend fun load(): SignInMethod? = withContext(Dispatchers.IO) {
        if (file.exists()) SignInMethod.of(file.readText()) else null
    }

    override suspend fun save(method: SignInMethod?): Unit = withContext(Dispatchers.IO) {
        if (method == null) {
            if (!file.delete() && file.exists()) throw IOException("The sign-in method could not be removed")
        } else {
            file.parentFile?.mkdirs()
            file.writeText(method.id)
        }
    }
}

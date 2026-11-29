package dev.yoann.githubtrend.data

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Android hands the app-private directory at startup; the core creates the
 * database and logs there.
 */
object AndroidData {
    var directory: String = ""
}

actual fun appDataDirectory(): String = AndroidData.directory

actual val ioDispatcher: CoroutineDispatcher = Dispatchers.IO

/**
 * Android has no synchronous file picker, so the backup lands in the app's own
 * folder and the settings page shows the path; the file can be shared from
 * there with any file manager.
 */
private fun backupFile() = File(appDataDirectory(), "github-trend-preferences.json")

actual suspend fun saveTextFile(suggestedName: String, text: String): String? =
    withContext(Dispatchers.IO) {
        runCatching {
            val target = backupFile()
            target.parentFile?.mkdirs()
            target.writeText(text)
            target.absolutePath
        }.getOrNull()
    }

actual suspend fun readTextFile(): String? = withContext(Dispatchers.IO) {
    val source = backupFile()
    if (source.exists()) runCatching { source.readText() }.getOrNull() else null
}

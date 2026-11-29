package dev.yoann.githubtrend.data

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import android.content.ClipData
import android.content.ClipboardManager
import java.io.File

/**
 * Android hands the app-private directory at startup; the core creates the
 * database and logs there.
 */
object AndroidData {
    var directory: String = ""

    /** Set by the activity; the clipboard needs a context, not an activity. */
    var context: android.content.Context? = null
}

actual fun appDataDirectory(): String = AndroidData.directory

actual fun imageCacheDirectory(): String {
    val context = AndroidData.context
        ?: return File(appDataDirectory(), "images").absolutePath
    return File(context.cacheDir, "images").absolutePath
}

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

actual fun copyToClipboard(text: String) {
    val context = AndroidData.context ?: return
    val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return
    clipboard.setPrimaryClip(ClipData.newPlainText("GitHub Trend", text))
}

actual fun platformDescription(): String {
    val arch = android.os.Build.SUPPORTED_ABIS.firstOrNull().orEmpty()
    return "Android ${android.os.Build.VERSION.RELEASE} ($arch) · SDK ${android.os.Build.VERSION.SDK_INT}"
}

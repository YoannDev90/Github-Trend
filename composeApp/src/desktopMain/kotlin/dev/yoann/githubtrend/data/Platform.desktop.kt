package dev.yoann.githubtrend.data

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.awt.FileDialog
import java.awt.Frame
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.io.File

actual fun appDataDirectory(): String {
    val home = System.getProperty("user.home")
    val os = System.getProperty("os.name").lowercase()
    val base = when {
        os.contains("win") -> System.getenv("LOCALAPPDATA") ?: home
        os.contains("mac") -> "$home/Library/Application Support"
        else -> System.getenv("XDG_DATA_HOME") ?: "$home/.local/share"
    }
    return File(base, "Github_Trend").absolutePath
}

actual fun imageCacheDirectory(): String = File(appDataDirectory(), "images").absolutePath

actual val ioDispatcher: CoroutineDispatcher = Dispatchers.IO

actual suspend fun saveTextFile(suggestedName: String, text: String): String? =
    withContext(Dispatchers.IO) {
        val dialog = FileDialog(null as Frame?, "Export preferences", FileDialog.SAVE)
        dialog.file = suggestedName
        dialog.isVisible = true
        val name = dialog.file ?: return@withContext null
        val target = File(dialog.directory ?: return@withContext null, name)
        runCatching {
            target.writeText(text)
            target.absolutePath
        }.getOrNull()
    }

actual suspend fun readTextFile(): String? = withContext(Dispatchers.IO) {
    val dialog = FileDialog(null as Frame?, "Import preferences", FileDialog.LOAD)
    dialog.file = "*.json"
    dialog.isVisible = true
    val name = dialog.file ?: return@withContext null
    val source = File(dialog.directory ?: return@withContext null, name)
    runCatching { source.readText() }.getOrNull()
}

actual fun copyToClipboard(text: String) {
    Toolkit.getDefaultToolkit().systemClipboard
        .setContents(StringSelection(text), null)
}

actual fun platformDescription(): String {
    val os = System.getProperty("os.name").orEmpty()
    val version = System.getProperty("os.version").orEmpty()
    val arch = System.getProperty("os.arch").orEmpty()
    val runtime = System.getProperty("java.version").orEmpty()
    return "$os $version ($arch) · JVM $runtime"
}

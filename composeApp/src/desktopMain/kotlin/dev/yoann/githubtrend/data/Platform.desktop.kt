package dev.yoann.githubtrend.data

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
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

actual val ioDispatcher: CoroutineDispatcher = Dispatchers.IO

package dev.yoann.githubtrend.data

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

/**
 * Android hands the app-private directory at startup; the core creates the
 * database and logs there.
 */
object AndroidData {
    var directory: String = ""
}

actual fun appDataDirectory(): String = AndroidData.directory

actual val ioDispatcher: CoroutineDispatcher = Dispatchers.IO

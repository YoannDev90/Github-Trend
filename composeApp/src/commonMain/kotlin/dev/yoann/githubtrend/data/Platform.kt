package dev.yoann.githubtrend.data

import kotlinx.coroutines.CoroutineDispatcher

/**
 * Platform data directory. On purpose it keeps the folder name earlier releases
 * used (`Github_Trend`), so the SQLite cache and config carry over.
 */
expect fun appDataDirectory(): String

/** Dispatchers.IO is JVM-only; iOS will map this to Dispatchers.Default. */
expect val ioDispatcher: CoroutineDispatcher

/** Writes `text` to a file the user picked; null when the picker was cancelled. */
expect suspend fun saveTextFile(suggestedName: String, text: String): String?

/** Reads back a file the user picked; null when cancelled or unreadable. */
expect suspend fun readTextFile(): String?

/** Puts text on the system clipboard; there is no clipboard API in common code. */
expect fun copyToClipboard(text: String)

/** OS, architecture and runtime, for the about card. */
expect fun platformDescription(): String

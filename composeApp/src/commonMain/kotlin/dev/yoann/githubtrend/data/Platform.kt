package dev.yoann.githubtrend.data

import kotlinx.coroutines.CoroutineDispatcher

/**
 * Platform data directory. On purpose it is the same folder name the Avalonia
 * app used (`Github_Trend`), so the SQLite cache and config carry over.
 */
expect fun appDataDirectory(): String

/** Dispatchers.IO is JVM-only; iOS will map this to Dispatchers.Default. */
expect val ioDispatcher: CoroutineDispatcher

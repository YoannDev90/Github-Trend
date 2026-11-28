package dev.yoann.githubtrend.data

import kotlinx.coroutines.CoroutineDispatcher

/**
 * Platform data directory. On purpose it keeps the folder name earlier releases
 * used (`Github_Trend`), so the SQLite cache and config carry over.
 */
expect fun appDataDirectory(): String

/** Dispatchers.IO is JVM-only; iOS will map this to Dispatchers.Default. */
expect val ioDispatcher: CoroutineDispatcher

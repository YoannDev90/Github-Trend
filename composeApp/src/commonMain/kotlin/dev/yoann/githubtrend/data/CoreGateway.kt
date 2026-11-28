package dev.yoann.githubtrend.data

import dev.yoann.githubtrend.core.CacheStats
import dev.yoann.githubtrend.core.GhTrendCore
import dev.yoann.githubtrend.core.LanguageColor
import dev.yoann.githubtrend.core.TrendingRepo
import dev.yoann.githubtrend.core.TrendingResult
import kotlinx.coroutines.withContext

/**
 * Thin coroutine facade over the generated UniFFI bindings.
 *
 * Core calls are blocking by design, so every call is moved to the IO
 * dispatcher. Nothing else in the app touches [GhTrendCore] directly.
 */
class CoreGateway(dataDir: String = appDataDirectory()) : AutoCloseable {

    private val core = GhTrendCore(dataDir)

    val info = core.info()

    suspend fun trending(
        since: String,
        language: String?,
        force: Boolean,
    ): TrendingResult = withContext(ioDispatcher) {
        core.fetchTrending(since, language, force)
    }

    /** Paint instantly from the database, even if the cache is expired. */
    suspend fun cachedTrending(since: String, language: String?): List<TrendingRepo> =
        withContext(ioDispatcher) { core.cachedTrending(since, language) }

    suspend fun languageColors(force: Boolean = false): List<LanguageColor> =
        withContext(ioDispatcher) { core.languageColors(force) }

    /** Catalogue of languages the filter can offer; empty when unreachable. */
    suspend fun languages(force: Boolean = false): List<String> =
        withContext(ioDispatcher) { core.languages(force) }

    suspend fun cacheStats(): CacheStats = withContext(ioDispatcher) { core.cacheStats() }

    override fun close() = core.close()
}

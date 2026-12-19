package dev.yoann.githubtrend.data

import dev.yoann.githubtrend.core.ApiQuota
import dev.yoann.githubtrend.core.AuthSession
import dev.yoann.githubtrend.core.CacheStats
import dev.yoann.githubtrend.core.CacheTable
import dev.yoann.githubtrend.core.DeviceCode
import dev.yoann.githubtrend.core.RepoActionState
import dev.yoann.githubtrend.core.GhTrendCore
import dev.yoann.githubtrend.core.LanguageColor
import dev.yoann.githubtrend.core.LanguageStat
import dev.yoann.githubtrend.core.LogScope
import dev.yoann.githubtrend.core.Preferences
import dev.yoann.githubtrend.core.RepoFacts
import dev.yoann.githubtrend.core.RepoListMembership
import dev.yoann.githubtrend.core.RepoActionRow
import dev.yoann.githubtrend.core.StarList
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

    /**
     * One request per language and per real period, merged by the core: the
     * upstream only knows a single language and has no "all time".
     */
    suspend fun trending(
        since: String,
        languages: List<String>,
        force: Boolean,
    ): TrendingResult = withContext(ioDispatcher) {
        core.fetchTrending(since, languages, force)
    }

    /** Paint instantly from the database, even if the cache is expired. */
    suspend fun cachedTrending(since: String, languages: List<String>): List<TrendingRepo> =
        withContext(ioDispatcher) { core.cachedTrending(since, languages) }

    suspend fun languageColors(force: Boolean = false): List<LanguageColor> =
        withContext(ioDispatcher) { core.languageColors(force) }

    /** Catalogue of languages the filter can offer; empty when unreachable. */
    suspend fun languages(force: Boolean = false): List<String> =
        withContext(ioDispatcher) { core.languages(force) }

    /** Every language, ordered by how much of it the cache has seen. */
    suspend fun languageStats(force: Boolean = false): List<LanguageStat> =
        withContext(ioDispatcher) { core.languageStats(force) }

    /** What is left of the hourly API quota, read from the last response headers. */
    suspend fun apiQuota(): ApiQuota = withContext(ioDispatcher) { core.apiQuota() }

    suspend fun cacheStats(): CacheStats = withContext(ioDispatcher) { core.cacheStats() }

    suspend fun clearCache(table: CacheTable): Long =
        withContext(ioDispatcher) { core.clearCache(table).toLong() }

    /** Licence, topics, last-push age; cached an hour inside the core. */
    /**
     * Counters, licence, topics, languages and dates for the given repositories.
     * The core batches twenty per GraphQL request and serves whatever is cached.
     */
    suspend fun repoFacts(fullNames: List<String>, force: Boolean = false): List<RepoFacts> =
        withContext(ioDispatcher) { core.repoFacts(fullNames, force) }

    /** One REST request, folded into the cached facts so a reopen is free. */
    suspend fun contributorTotal(fullName: String, force: Boolean = false): Long =
        withContext(ioDispatcher) { core.contributorTotal(fullName, force).toLong() }

    // ── Preferences ────────────────────────────────────────────────────────

    suspend fun preferences(): Preferences = withContext(ioDispatcher) { core.preferences() }

    suspend fun savePreferences(preferences: Preferences): Preferences =
        withContext(ioDispatcher) { core.savePreferences(preferences) }

    suspend fun exportPreferences(): String = withContext(ioDispatcher) { core.exportPreferences() }

    suspend fun importPreferences(json: String): Preferences =
        withContext(ioDispatcher) { core.importPreferences(json) }

    suspend fun logTail(lines: Int, levels: List<String>): String =
        withContext(ioDispatcher) { core.logTailFiltered(lines.toUInt(), levels) }

    suspend fun clearLogs(scope: LogScope): Long =
        withContext(ioDispatcher) { core.clearLogs(scope).toLong() }

    suspend fun logFile(): String = withContext(ioDispatcher) { core.logFile() }

    // ── GitHub account ─────────────────────────────────────────────────────

    suspend fun authSession(): AuthSession? = withContext(ioDispatcher) { core.authSession() }

    suspend fun authBegin(): DeviceCode = withContext(ioDispatcher) { core.authBegin() }

    /** Stops a running [authAwait] from the UI thread, without waiting for it. */
    fun authCancel() = core.authCancel()

    /** Blocks until the user approves the code, so it must run off the UI thread. */
    suspend fun authAwait(deviceCode: String, intervalSeconds: Long, expiresInSeconds: Long): AuthSession =
        withContext(ioDispatcher) {
            core.authAwait(deviceCode, intervalSeconds.toULong(), expiresInSeconds.toULong())
        }

    suspend fun authSignOut() = withContext(ioDispatcher) { core.authSignOut() }

    suspend fun repoActionState(owner: String, name: String): RepoActionState =
        withContext(ioDispatcher) { core.repoActionState(owner, name) }

    suspend fun setStar(owner: String, name: String, starred: Boolean): RepoActionState =
        withContext(ioDispatcher) { core.setStar(owner, name, starred) }

    suspend fun setWatch(owner: String, name: String, watching: Boolean): RepoActionState =
        withContext(ioDispatcher) { core.setWatch(owner, name, watching) }

    // ── Star lists ─────────────────────────────────────────────────────────

    suspend fun starLists(): List<StarList> = withContext(ioDispatcher) { core.starLists() }

    suspend fun repoActionStates(slugs: List<String>): List<RepoActionRow> =
        withContext(ioDispatcher) { core.repoActionStates(slugs) }

    suspend fun repoListMembership(owner: String, name: String): RepoListMembership =
        withContext(ioDispatcher) { core.repoListMembership(owner, name) }

    suspend fun createStarList(name: String, description: String?, isPrivate: Boolean): StarList =
        withContext(ioDispatcher) { core.createStarList(name, description, isPrivate) }

    suspend fun setRepoLists(owner: String, name: String, listIds: List<String>) =
        withContext(ioDispatcher) { core.setRepoLists(owner, name, listIds) }

    // ── Hidden repositories ────────────────────────────────────────────────

    suspend fun dismissedRepos(): List<String> = withContext(ioDispatcher) { core.dismissedRepos() }

    suspend fun dismissRepo(fullName: String) = withContext(ioDispatcher) { core.dismissRepo(fullName) }

    suspend fun restoreRepo(fullName: String) = withContext(ioDispatcher) { core.restoreRepo(fullName) }

    suspend fun restoreAllRepos(): Long = withContext(ioDispatcher) { core.restoreAllRepos().toLong() }

    override fun close() = core.close()
}

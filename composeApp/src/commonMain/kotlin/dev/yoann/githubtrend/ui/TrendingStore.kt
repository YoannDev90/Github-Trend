package dev.yoann.githubtrend.ui

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.yoann.githubtrend.core.ApiQuota
import dev.yoann.githubtrend.core.CoreException
import dev.yoann.githubtrend.core.DataSource
import dev.yoann.githubtrend.core.CacheStats
import dev.yoann.githubtrend.core.CacheTable
import dev.yoann.githubtrend.core.CoreInfo
import dev.yoann.githubtrend.core.LanguageStat
import dev.yoann.githubtrend.core.LogScope
import dev.yoann.githubtrend.core.Preferences
import dev.yoann.githubtrend.core.RepoFacts
import dev.yoann.githubtrend.core.TrendingRepo
import dev.yoann.githubtrend.data.CoreGateway
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

enum class TimeRange(val apiValue: String) {
    Daily("daily"),
    Weekly("weekly"),
    Monthly("monthly"),
    AllTime("all"),
}

data class TrendingUiState(
    val repos: List<TrendingRepo> = emptyList(),
    val colors: Map<String, String> = emptyMap(),
    val catalog: List<String> = emptyList(),
    val feedLanguages: List<String> = emptyList(),
    val since: TimeRange = TimeRange.Daily,
    /** Empty means every language; more than one is filtered locally. */
    val selectedLanguages: Set<String> = emptySet(),
    val query: String = "",
    val isLoading: Boolean = false,
    val source: DataSource? = null,
    val error: String? = null,
    /** Repositories the user hid, alphabetically. */
    val dismissed: List<String> = emptyList(),
    val prefs: Preferences = Preferences(
        theme = "system",
        accent = null,
        autoRefresh = false,
        autoRefreshMinutes = 15u,
        rememberPeriod = true,
        lastPeriod = "daily",
        lastLanguages = emptyList(),
        density = "comfortable",
        showAvatars = true,
        showLanguageMix = true,
        showBanners = true,
        showTopics = true,
        confirmUnstar = true,
        confirmUnwatch = true,
        enrichmentLimit = 20u,
        trendingCacheHours = 3u,
        detailsCacheHours = 6u,
        requestTimeoutSeconds = 20u,
        maxRetries = 2u,
        logLevel = "info",
    ),
    /** slug -> contributor count, only for the sheets that were opened. */
    val contributorTotals: Map<String, Long> = emptyMap(),
    val stats: CacheStats? = null,
    /** Catalogue languages ordered by measured usage, zeroes last. */
    val languageStats: List<LanguageStat> = emptyList(),
    /** slug -> counters, licence, topics, language mix, dates. */
    val facts: Map<String, RepoFacts> = emptyMap(),
    /** slug of the repository whose detail sheet is open. */
    val sheet: String? = null,
    /** What is left of the hourly API quota, refreshed after each enrichment. */
    val quota: ApiQuota? = null,
) {
    /**
     * True when GitHub's hourly allowance is spent and some rows are still
     * bare, which is the only case the notice explains. Requiring bare rows
     * also keeps a quota read before the window reset from nagging over a
     * fully enriched feed.
     */
    val quotaExhausted: Boolean
        get() = prefs.enrichmentLimit > 0u &&
            quota?.depleted == true &&
            repos.any { it.fullName !in facts }

    /**
     * Feed languages first (most represented first), then the whole catalogue.
     * [feedLanguages] is only refreshed from an unfiltered page: rebuilding it
     * from the filtered page would leave the selected language alone in the list.
     */
    val languages: List<String>
        get() = (feedLanguages + selectedLanguages.toList() + catalog).distinct()

    /** Every catalogue language, most used first; the rail follows this order. */
    val railLanguages: List<LanguageStat>
        get() = languageStats

    /** Phones keep a short chip row: the active choices plus the feed ones. */
    val quickLanguages: List<String>
        get() = (selectedLanguages.toList() + feedLanguages).distinct()

    /** One request per language; the core merges them. */
    val fetchLanguages: List<String> get() = selectedLanguages.sorted()

    val hiddenCount: Int get() = dismissed.size

    val visibleRepos: List<TrendingRepo>
        get() {
            val hidden = dismissed.toSet()
            val needle = query.trim().lowercase()

            return repos.filter { repo ->
                val languageMatches = selectedLanguages.isEmpty() || repo.language in selectedLanguages
                val queryMatches = needle.isEmpty() ||
                    repo.fullName.lowercase().contains(needle) ||
                    repo.description?.lowercase()?.contains(needle) == true ||
                    repo.language?.lowercase()?.contains(needle) == true
                repo.fullName !in hidden && languageMatches && queryMatches
            }
        }
}

/** Distinct languages, most represented first, then alphabetically. */
internal fun orderLanguages(languages: Iterable<String?>): List<String> =
    languages.filterNotNull()
        .filter { it.isNotBlank() }
        .groupingBy { it }
        .eachCount()
        .entries
        .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
        .map { it.key }

/** The language a search query names, if it names one. */
internal fun namedLanguage(query: String, languages: Iterable<String>): String? {
    val needle = query.trim()
    if (needle.isEmpty()) return null
    return languages.firstOrNull { it.equals(needle, ignoreCase = true) }
}

/** Long enough to collapse a burst of toggles, short enough to survive a quit. */
private const val PREFS_SAVE_DELAY_MS = 200L

/**
 * Screen-level state. Deliberately framework-free (no ViewModel dependency):
 * the Compose tree owns the lifetime and [CoreGateway] owns the data.
 */
@Stable
class TrendingStore(
    private val gateway: CoreGateway,
    private val scope: CoroutineScope,
) {
    var state by mutableStateOf(TrendingUiState())
        private set

    val appVersion: String = gateway.info.version
    val info: CoreInfo = gateway.info

    private var loadJob: Job? = null
    private var prefsJob: Job? = null
    private var started = false
    private val factsInFlight = mutableSetOf<String>()
    private val contributorsInFlight = mutableSetOf<String>()

    fun start() {
        if (started) return
        started = true
        // Read the stored preferences first so the first fetch already uses the
        // remembered period and languages; loading them afterwards cancelled
        // that fetch and issued a second one.
        scope.launch {
            val prefs = runCatching { gateway.preferences() }.getOrNull()
            if (prefs != null) {
                state = state.copy(prefs = prefs)
                if (prefs.rememberPeriod) {
                    val period = TimeRange.entries.firstOrNull { it.apiValue == prefs.lastPeriod }
                    if (period != null && period != state.since) {
                        state = state.copy(since = period)
                    }
                    val remembered = prefs.lastLanguages.toSet()
                    if (remembered != state.selectedLanguages) {
                        state = state.copy(selectedLanguages = remembered)
                    }
                }
            }
            loadColors()
            loadCatalogue()
            loadDismissed()
            paintFromCache()
            refresh(force = false)
        }
    }

    fun refresh(force: Boolean = true) {
        loadJob?.cancel()
        val snapshot = state
        state = snapshot.copy(isLoading = true, error = null)

        loadJob = scope.launch {
            try {
                val result = gateway.trending(
                    since = snapshot.since.apiValue,
                    languages = snapshot.fetchLanguages,
                    force = force,
                )
                state = state.copy(
                    repos = result.repos,
                    feedLanguages = if (snapshot.selectedLanguages.isEmpty()) {
                        orderLanguages(result.repos.map { it.language })
                    } else {
                        state.feedLanguages
                    },
                    source = result.source,
                    isLoading = false,
                    error = null,
                )
                loadCatalogue()
            } catch (error: CancellationException) {
                throw error
            } catch (error: CoreException) {
                state = state.copy(
                    isLoading = false,
                    error = error.message ?: "core error",
                )
            } catch (error: Throwable) {
                state = state.copy(
                    isLoading = false,
                    error = error.message ?: "unexpected error",
                )
            }
        }
    }

    fun selectRange(range: TimeRange) {
        if (range == state.since) return
        rememberPeriod(range)
        state = state.copy(since = range, repos = emptyList(), source = null)
        paintFromCache()
        refresh(force = false)
    }

    fun toggleLanguage(language: String) {
        val next = if (language in state.selectedLanguages) {
            state.selectedLanguages - language
        } else {
            state.selectedLanguages + language
        }
        applyLanguages(next)
    }

    fun clearLanguages() = applyLanguages(emptySet())

    /** Opens the feed of one language, which is what typing its name implies. */
    fun showLanguage(language: String) {
        state = state.copy(query = "")
        applyLanguages(setOf(language))
    }

    private fun applyLanguages(next: Set<String>) {
        if (next == state.selectedLanguages) return
        rememberLanguages(next)
        state = state.copy(selectedLanguages = next, repos = emptyList(), source = null)
        paintFromCache()
        refresh(force = false)
    }

    fun setQuery(query: String) {
        state = state.copy(query = query)
    }

    /** Hiding is local and instant: the row disappears, the feed keeps it. */
    /**
     * Facts for the rows on screen, in one call. The core skips whatever is
     * still cached and packs twenty repositories into a single GraphQL request,
     * so a full feed costs one point of quota.
     */
    fun loadFacts(repos: List<TrendingRepo>) {
        val budget = state.prefs.enrichmentLimit.toInt()
        val missing = if (budget == 0) {
            emptyList()
        } else {
            repos.map { it.fullName }
                .filter { it !in state.facts && it !in factsInFlight }
                .take(budget)
        }
        factsInFlight += missing

        scope.launch {
            try {
                if (missing.isNotEmpty()) {
                    runCatching { gateway.repoFacts(missing) }.onSuccess { fetched ->
                        if (fetched.isNotEmpty()) {
                            state = state.copy(facts = state.facts + fetched.associateBy { it.fullName })
                        }
                    }
                }
                // Read even when nothing was asked for: the quota is what explains
                // a feed whose rows came back bare.
                runCatching { gateway.apiQuota() }.onSuccess { state = state.copy(quota = it) }
            } finally {
                factsInFlight -= missing
            }
        }
    }

    fun openSheet(repo: TrendingRepo) {
        state = state.copy(sheet = repo.fullName)
        loadContributorTotal(repo.fullName)
    }

    /**
     * The sheet shows how many people contributed; the core knows it only from
     * the REST endpoint, so the number arrives a moment after the sheet opens.
     */
    fun loadContributorTotal(slug: String) {
        if (slug in state.contributorTotals || slug in contributorsInFlight) return
        contributorsInFlight += slug
        scope.launch {
            try {
                runCatching { gateway.contributorTotal(slug) }
                    .onSuccess { total ->
                        if (total > 0) {
                            state = state.copy(contributorTotals = state.contributorTotals + (slug to total))
                        }
                    }
            } finally {
                contributorsInFlight -= slug
            }
        }
    }

    fun closeSheet() {
        state = state.copy(sheet = null)
    }

    fun dismiss(repo: TrendingRepo) {
        val slug = repo.fullName
        if (slug in state.dismissed) return

        state = state.copy(
            repos = state.repos.filterNot { it.fullName == slug },
            dismissed = state.dismissed + slug,
        )
        scope.launch {
            runCatching { gateway.dismissRepo(slug) }
        }
    }

    fun restoreHidden() {
        if (state.dismissed.isEmpty()) return
        state = state.copy(dismissed = emptyList())
        scope.launch {
            runCatching { gateway.restoreAllRepos() }
            paintFromCache()
            refresh(force = false)
        }
    }

    /** Puts one hidden repository back without touching the others. */
    fun restoreOne(slug: String) {
        if (slug !in state.dismissed) return
        state = state.copy(dismissed = state.dismissed - slug)
        scope.launch {
            runCatching { gateway.restoreRepo(slug) }
            paintFromCache()
            refresh(force = false)
        }
    }

    private fun loadDismissed() {
        scope.launch {
            runCatching { gateway.dismissedRepos() }.onSuccess { slugs ->
                if (slugs.isNotEmpty()) state = state.copy(dismissed = slugs)
            }
        }
    }

    // ── Preferences ────────────────────────────────────────────────────────

    fun loadPreferences() {
        scope.launch {
            runCatching { gateway.preferences() }.onSuccess { prefs ->
                state = state.copy(prefs = prefs)
            }
        }
    }

    /**
     * Saves on a short delay: a burst of toggles used to fire one write each,
     * and the answers could land out of order and put an older copy back.
     */
    fun updatePrefs(transform: (Preferences) -> Preferences) {
        val next = transform(state.prefs)
        if (next == state.prefs) return
        state = state.copy(prefs = next)
        prefsJob?.cancel()
        prefsJob = scope.launch {
            delay(PREFS_SAVE_DELAY_MS)
            runCatching { gateway.savePreferences(next) }.onSuccess { saved ->
                if (state.prefs == next) state = state.copy(prefs = saved)
            }
        }
    }

    suspend fun exportPreferences(): String = gateway.exportPreferences()

    /** Restores settings, including the remembered feed selection, without a restart. */
    suspend fun importPreferences(json: String): Preferences {
        prefsJob?.cancel()
        prefsJob = null
        val restored = gateway.importPreferences(json)
        state = state.copy(prefs = restored)
        if (restored.rememberPeriod) {
            val period = TimeRange.entries.firstOrNull { it.apiValue == restored.lastPeriod }
            val languages = restored.lastLanguages.toSet()
            if ((period != null && period != state.since) || languages != state.selectedLanguages) {
                state = state.copy(
                    since = period ?: state.since,
                    selectedLanguages = languages,
                    repos = emptyList(),
                    source = null,
                )
                paintFromCache()
                refresh(force = false)
            }
        }
        return restored
    }

    suspend fun logTail(lines: Int, levels: List<String>): String =
        runCatching { gateway.logTail(lines, levels) }.getOrDefault("")

    suspend fun clearLogs(scope: LogScope): Long = gateway.clearLogs(scope)

    fun refreshStats() {
        scope.launch {
            runCatching { gateway.cacheStats() }.onSuccess { stats -> state = state.copy(stats = stats) }
        }
    }

    fun clearCache(table: CacheTable) {
        scope.launch {
            runCatching { gateway.clearCache(table) }
            refreshStats()
            if (table == CacheTable.REPOSITORY_DETAILS) {
                state = state.copy(facts = emptyMap(), contributorTotals = emptyMap())
            }
            if (table == CacheTable.TRENDING || table == CacheTable.COLORS) {
                paintFromCache()
                refresh(force = true)
            }
        }
    }

    private fun rememberPeriod(range: TimeRange) {
        if (!state.prefs.rememberPeriod || state.prefs.lastPeriod == range.apiValue) return
        updatePrefs { it.copy(lastPeriod = range.apiValue) }
    }

    private fun rememberLanguages(languages: Set<String>) {
        if (!state.prefs.rememberPeriod) return
        if (state.prefs.lastLanguages.toSet() == languages) return
        updatePrefs { it.copy(lastLanguages = languages.toList()) }
    }

    private fun paintFromCache() {
        val snapshot = state
        scope.launch {
            val cached = runCatching { gateway.cachedTrending(snapshot.since.apiValue, snapshot.fetchLanguages) }
                .getOrDefault(emptyList())
            if (cached.isEmpty() || state.repos.isNotEmpty() || state.since != snapshot.since ||
                state.selectedLanguages != snapshot.selectedLanguages
            ) {
                return@launch
            }
            val seed = if (snapshot.selectedLanguages.isEmpty() && state.feedLanguages.isEmpty()) {
                orderLanguages(cached.map { it.language })
            } else {
                state.feedLanguages
            }
            state = state.copy(repos = cached, feedLanguages = seed, source = DataSource.CACHE)
        }
    }

    private fun loadCatalogue() {
        if (state.languageStats.isNotEmpty()) return
        scope.launch {
            runCatching { gateway.languageStats() }.onSuccess { stats ->
                if (stats.isNotEmpty()) {
                    state = state.copy(
                        languageStats = stats,
                        catalog = stats.map { it.language },
                    )
                }
            }
        }
    }

    private fun loadColors() {
        if (state.colors.isNotEmpty()) return
        scope.launch {
            runCatching { gateway.languageColors() }.onSuccess { colors ->
                state = state.copy(colors = colors.associate { it.language to it.color })
            }
        }
    }
}

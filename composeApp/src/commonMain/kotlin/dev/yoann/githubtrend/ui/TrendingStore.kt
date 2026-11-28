package dev.yoann.githubtrend.ui

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.yoann.githubtrend.core.CoreException
import dev.yoann.githubtrend.core.DataSource
import dev.yoann.githubtrend.core.TrendingRepo
import dev.yoann.githubtrend.data.CoreGateway
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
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
    val language: String? = null,
    val query: String = "",
    val isLoading: Boolean = false,
    val source: DataSource? = null,
    val error: String? = null,
    /** Repositories the user hid, oldest first. */
    val dismissed: List<String> = emptyList(),
) {
    /**
     * Feed languages first (most represented first), then the whole catalogue.
     * [feedLanguages] is only refreshed from an unfiltered page: rebuilding it
     * from the filtered page would leave the selected language alone in the list.
     */
    val languages: List<String>
        get() = (feedLanguages + listOfNotNull(language) + catalog).distinct()

    /** Phones keep a short chip row: the feed plus the active choice. */
    val quickLanguages: List<String>
        get() = (listOfNotNull(language) + feedLanguages).distinct()

    val hiddenCount: Int get() = dismissed.size

    val visibleRepos: List<TrendingRepo>
        get() {
            val hidden = dismissed.toSet()
            val needle = query.trim().lowercase()

            return repos.filter { repo ->
                val languageMatches = language == null || repo.language == language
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

    private var loadJob: Job? = null
    private var started = false

    fun start() {
        if (started) return
        started = true
        loadColors()
        loadCatalogue()
        loadDismissed()
        paintFromCache()
        refresh(force = false)
    }

    fun refresh(force: Boolean = true) {
        loadJob?.cancel()
        val snapshot = state
        state = snapshot.copy(isLoading = true, error = null)

        loadJob = scope.launch {
            try {
                val result = gateway.trending(
                    since = snapshot.since.apiValue,
                    language = snapshot.language,
                    force = force,
                )
                state = state.copy(
                    repos = result.repos,
                    feedLanguages = if (snapshot.language == null) {
                        orderLanguages(result.repos.map { it.language })
                    } else {
                        state.feedLanguages
                    },
                    source = result.source,
                    isLoading = false,
                    error = null,
                )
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
        state = state.copy(since = range, repos = emptyList(), source = null)
        paintFromCache()
        refresh(force = false)
    }

    fun selectLanguage(language: String?) {
        if (language == state.language) return
        state = state.copy(language = language, repos = emptyList(), source = null)
        paintFromCache()
        refresh(force = false)
    }

    fun setQuery(query: String) {
        state = state.copy(query = query)
    }

    /** Hiding is local and instant: the row disappears, the feed keeps it. */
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

    private fun loadDismissed() {
        scope.launch {
            runCatching { gateway.dismissedRepos() }.onSuccess { slugs ->
                if (slugs.isNotEmpty()) state = state.copy(dismissed = slugs)
            }
        }
    }

    private fun paintFromCache() {
        val snapshot = state
        scope.launch {
            val cached = runCatching { gateway.cachedTrending(snapshot.since.apiValue, snapshot.language) }
                .getOrDefault(emptyList())
            if (cached.isEmpty() || state.since != snapshot.since || state.language != snapshot.language) {
                return@launch
            }
            val seed = if (snapshot.language == null && state.feedLanguages.isEmpty()) {
                orderLanguages(cached.map { it.language })
            } else {
                state.feedLanguages
            }
            state = state.copy(repos = cached, feedLanguages = seed, source = DataSource.CACHE)
        }
    }

    private fun loadCatalogue() {
        if (state.catalog.isNotEmpty()) return
        scope.launch {
            runCatching { gateway.languages() }.onSuccess { names ->
                if (names.isNotEmpty()) state = state.copy(catalog = names)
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

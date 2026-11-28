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
    val since: TimeRange = TimeRange.Daily,
    val language: String? = null,
    val query: String = "",
    val isLoading: Boolean = false,
    val source: DataSource? = null,
    val error: String? = null,
    val reloads: Int = 0,
) {
    val languages: List<String>
        get() = repos.mapNotNull { it.language }.distinct().sorted()

    val visibleRepos: List<TrendingRepo>
        get() {
            val needle = query.trim().lowercase()
            return repos.filter { repo ->
                val languageMatches = language == null || repo.language == language
                val queryMatches = needle.isEmpty() ||
                    repo.fullName.lowercase().contains(needle) ||
                    repo.description?.lowercase()?.contains(needle) == true ||
                    repo.language?.lowercase()?.contains(needle) == true
                languageMatches && queryMatches
            }
        }
}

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

    private fun paintFromCache() {
        val snapshot = state
        scope.launch {
            val cached = runCatching { gateway.cachedTrending(snapshot.since.apiValue, snapshot.language) }
                .getOrDefault(emptyList())
            if (cached.isEmpty() || state.since != snapshot.since || state.language != snapshot.language) {
                return@launch
            }
            state = state.copy(repos = cached, source = DataSource.CACHE)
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

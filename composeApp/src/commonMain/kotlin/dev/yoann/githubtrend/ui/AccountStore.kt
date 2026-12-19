package dev.yoann.githubtrend.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.yoann.githubtrend.core.AuthSession
import dev.yoann.githubtrend.core.DeviceCode
import dev.yoann.githubtrend.core.StarList
import dev.yoann.githubtrend.core.TrendingRepo
import dev.yoann.githubtrend.data.CoreGateway
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

data class AccountUiState(
    val session: AuthSession? = null,
    val deviceCode: DeviceCode? = null,
    val busy: Boolean = false,
    val error: String? = null,
    /** slug -> starred, filled lazily per visible repository. */
    val starred: Map<String, Boolean> = emptyMap(),
    val watched: Map<String, Boolean> = emptyMap(),
    /** Slugs with a mutation in flight, so the button can be disabled. */
    val pending: Set<String> = emptySet(),
) {
    val signedIn: Boolean get() = session != null

    fun isStarred(slug: String) = starred[slug] == true

    fun isWatched(slug: String) = watched[slug] == true

    fun isPending(slug: String) = slug in pending
}

/** A toggle that waits for the user before it touches GitHub. */
data class PendingConfirmation(val repo: TrendingRepo, val star: Boolean)

/**
 * The GitHub account: device-flow sign-in, the stored session, and the
 * star/watch toggles.
 *
 * Mutations are optimistic: the button flips immediately, then GitHub's answer
 * either confirms it or reverts that repository's state.
 */
class AccountStore(
    private val gateway: CoreGateway,
    private val scope: CoroutineScope,
) {
    var state by mutableStateOf(AccountUiState())
        private set
    private val actionsInFlight = mutableSetOf<String>()

    /** Set when dropping a star or a watch needs an explicit yes. */
    var confirmation by mutableStateOf<PendingConfirmation?>(null)
        private set

    private var signInJob: Job? = null
    private var started = false

    fun start() {
        if (started) return
        started = true
        scope.launch {
            runCatching { gateway.authSession() }.onSuccess { session ->
                state = state.copy(session = session)
            }
        }
    }

    fun signIn() {
        if (state.busy) return
        state = state.copy(busy = true, error = null, deviceCode = null)

        signInJob = scope.launch {
            try {
                val code = gateway.authBegin()
                state = state.copy(deviceCode = code)
                val session = gateway.authAwait(
                    deviceCode = code.deviceCode,
                    intervalSeconds = code.intervalSeconds.toLong(),
                    expiresInSeconds = code.expiresInSeconds.toLong(),
                )
                state = state.copy(session = session, deviceCode = null, busy = false)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                state = state.copy(busy = false, deviceCode = null, error = error.message)
            }
        }
    }

    fun cancelSignIn() {
        runCatching { gateway.authCancel() }
        signInJob?.cancel()
        signInJob = null
        state = state.copy(busy = false, deviceCode = null)
    }

    fun signOut() {
        runCatching { gateway.authCancel() }
        signInJob?.cancel()
        signInJob = null
        confirmation = null
        scope.launch {
            runCatching { gateway.authSignOut() }
            state = AccountUiState()
        }
    }

    /**
     * Asks GitHub which of the visible repositories are already starred or
     * watched. One batched request rather than one per repository: the
     * sequential version spent five seconds of round trips on a cold start.
     */
    fun seedActions(repos: List<TrendingRepo>) {
        if (!state.signedIn) return
        val missing = repos.map { it.fullName }
            .filter { it !in state.starred && it !in actionsInFlight }
        if (missing.isEmpty()) return
        actionsInFlight += missing

        scope.launch {
            try {
                runCatching { gateway.repoActionStates(missing) }
                    .onSuccess { rows ->
                        if (rows.isEmpty()) return@onSuccess
                        state = state.copy(
                            starred = state.starred + rows.associate { it.fullName to it.state.starred },
                            watched = state.watched + rows.associate { it.fullName to it.state.watching },
                        )
                    }
            } finally {
                actionsInFlight -= missing
            }
        }
    }

    // ── Star lists ─────────────────────────────────────────────────────────

    suspend fun starLists(): List<StarList> = gateway.starLists()

    suspend fun listMembership(repo: TrendingRepo): List<String> =
        gateway.repoListMembership(repo.owner, repo.repoName).listIds

    suspend fun createStarList(name: String, isPrivate: Boolean): StarList =
        gateway.createStarList(name, null, isPrivate)

    /** Lists only hold starred repositories, so saving stars the repo first. */
    suspend fun saveLists(repo: TrendingRepo, listIds: List<String>) {
        if (listIds.isNotEmpty() && !state.isStarred(repo.fullName)) {
            val starred = gateway.setStar(repo.owner, repo.repoName, true)
            state = state.copy(starred = state.starred + (repo.fullName to starred.starred))
        }
        gateway.setRepoLists(repo.owner, repo.repoName, listIds)
    }

    fun toggleStar(repo: TrendingRepo, confirm: Boolean = false) =
        toggle(repo, star = true, confirm = confirm)

    fun toggleWatch(repo: TrendingRepo, confirm: Boolean = false) =
        toggle(repo, star = false, confirm = confirm)

    /** Runs the toggle the user just approved. */
    fun confirmPending() {
        val pending = confirmation ?: return
        confirmation = null
        toggle(pending.repo, star = pending.star, confirm = false)
    }

    fun dismissConfirmation() {
        confirmation = null
    }

    fun clearError() {
        if (state.error != null) state = state.copy(error = null)
    }

    private fun toggle(repo: TrendingRepo, star: Boolean, confirm: Boolean) {
        if (!state.signedIn || state.isPending(repo.fullName)) return

        val slug = repo.fullName
        val wanted = if (star) !state.isStarred(slug) else !state.isWatched(slug)
        // Adding something is harmless; taking it away is what deserves a question.
        if (!wanted && confirm) {
            confirmation = PendingConfirmation(repo, star)
            return
        }
        val previous = if (star) state.starred[slug] else state.watched[slug]

        state = if (star) {
            state.copy(
                starred = state.starred + (slug to wanted),
                pending = state.pending + slug,
                error = null,
            )
        } else {
            state.copy(
                watched = state.watched + (slug to wanted),
                pending = state.pending + slug,
                error = null,
            )
        }

        scope.launch {
            try {
                val result = if (star) {
                    gateway.setStar(repo.owner, repo.repoName, wanted)
                } else {
                    gateway.setWatch(repo.owner, repo.repoName, wanted)
                }
                state = state.copy(
                    starred = state.starred + (slug to result.starred),
                    watched = state.watched + (slug to result.watching),
                    pending = state.pending - slug,
                )
            } catch (error: Throwable) {
                // Revert this repository only: another toggle may have landed
                // while this request was in flight.
                state = if (star) {
                    state.copy(
                        starred = if (previous == null) {
                            state.starred - slug
                        } else {
                            state.starred + (slug to previous)
                        },
                        pending = state.pending - slug,
                        error = error.message,
                    )
                } else {
                    state.copy(
                        watched = if (previous == null) {
                            state.watched - slug
                        } else {
                            state.watched + (slug to previous)
                        },
                        pending = state.pending - slug,
                        error = error.message,
                    )
                }
            }
        }
    }
}

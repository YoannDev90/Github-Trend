package dev.yoann.githubtrend.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.yoann.githubtrend.core.AuthSession
import dev.yoann.githubtrend.core.DeviceCode
import dev.yoann.githubtrend.core.TrendingRepo
import dev.yoann.githubtrend.data.CoreGateway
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

/**
 * The GitHub account: device-flow sign-in, the stored session, and the
 * star/watch toggles.
 *
 * Mutations are optimistic: the button flips immediately, then GitHub's answer
 * either confirms it or reverts the whole account state.
 */
class AccountStore(
    private val gateway: CoreGateway,
    private val scope: CoroutineScope,
) {
    var state by mutableStateOf(AccountUiState())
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
            } catch (error: Throwable) {
                state = state.copy(busy = false, deviceCode = null, error = error.message)
            }
        }
    }

    fun cancelSignIn() {
        signInJob?.cancel()
        signInJob = null
        state = state.copy(busy = false, deviceCode = null)
    }

    fun signOut() {
        signInJob?.cancel()
        signInJob = null
        scope.launch {
            runCatching { gateway.authSignOut() }
            state = AccountUiState()
        }
    }
}

package dev.yoann.githubtrend.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.compose.LocalPlatformContext
import coil3.disk.DiskCache
import coil3.network.ktor3.KtorNetworkFetcherFactory
import coil3.request.crossfade
import dev.yoann.githubtrend.data.imageCacheDirectory
import okio.Path.Companion.toPath
import dev.yoann.githubtrend.data.CoreGateway
import dev.yoann.githubtrend.resources.Res
import dev.yoann.githubtrend.resources.boot_failed
import dev.yoann.githubtrend.resources.error_title
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.stringResource

/**
 * [startAt] opens a screen straight away instead of the feed. It exists so the
 * screenshot job can photograph settings, the theme editor and the log without
 * clicking through the app, where every click is a coordinate that goes stale.
 */
@Composable
fun App(startAt: StartScreen = StartScreen.Feed) {
    val context = LocalPlatformContext.current
    LaunchedEffect(Unit) {
        SingletonImageLoader.setSafe {
            ImageLoader.Builder(context)
                .components { add(KtorNetworkFetcherFactory()) }
                // A 96 MB ceiling keeps the avatars and banners of weeks of
                // browsing without letting the folder grow unnoticed.
                .diskCache {
                    DiskCache.Builder()
                        .directory(imageCacheDirectory().toPath())
                        .maxSizeBytes(96L * 1024 * 1024)
                        .build()
                }
                .crossfade(true)
                .build()
        }
    }

    // Opening SQLite, reading the key and initialising logging are file I/O;
    // doing that during composition blocks the first frame (and the main thread
    // on Android).
    val boot by produceState<Result<CoreGateway>?>(initialValue = null) {
        value = withContext(Dispatchers.IO) { runCatching { CoreGateway() } }
    }
    val gateway = boot?.getOrNull()
    val scope = rememberCoroutineScope()
    val store = remember(gateway) { gateway?.let { TrendingStore(it, scope) } }
    val account = remember(gateway) { gateway?.let { AccountStore(it, scope) } }

    val prefs = store?.state?.prefs
    GithubTrendTheme(mode = prefs?.theme ?: "system", accent = prefs?.accent) {
        if (boot == null) {
            BootLoading()
        } else if (gateway != null && store != null && account != null) {
            LaunchedEffect(store, account) {
                store.start()
                account.start()
            }
            DisposableEffect(gateway) { onDispose { gateway.close() } }

            val prefs = store.state.prefs
            LaunchedEffect(prefs.autoRefresh, prefs.autoRefreshMinutes) {
                if (!prefs.autoRefresh) return@LaunchedEffect
                while (true) {
                    delay(prefs.autoRefreshMinutes.toLong() * 60_000L)
                    store.refresh(force = true)
                }
            }

            // enableEdgeToEdge() draws behind the system bars on Android; keep
            // the header and the last row inside the safe area.
            Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                TrendingScreen(store, account, startAt)
            }
        } else {
            BootFailure(boot?.exceptionOrNull())
        }
    }
}

@Composable
private fun BootLoading() {
    Box(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
        contentAlignment = Alignment.Center,
    ) {
        CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(28.dp))
    }
}

@Composable
private fun BootFailure(error: Throwable?) {
    Box(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(32.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                stringResource(Res.string.error_title),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.error,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                stringResource(Res.string.boot_failed),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            error?.message?.let { message ->
                Spacer(Modifier.height(12.dp))
                Text(
                    message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

package dev.yoann.githubtrend

import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import dev.yoann.githubtrend.resources.Res
import dev.yoann.githubtrend.resources.app_name
import dev.yoann.githubtrend.ui.App
import org.jetbrains.compose.resources.stringResource

fun main() {
    configureNativeLibraryPath()
    application {
        Window(
            onCloseRequest = ::exitApplication,
            title = stringResource(Res.string.app_name),
            state = rememberWindowState(width = 1240.dp, height = 860.dp),
        ) {
            App()
        }
    }
}

/**
 * JNA needs a filesystem path to the Rust cdylib. `:run` injects
 * `jna.library.path`; packaged builds get the library from jpackage's
 * `compose.application.resources.dir`.
 */
private fun configureNativeLibraryPath() {
    if (System.getProperty("jna.library.path") != null) return

    val packaged = System.getProperty("compose.application.resources.dir")
    if (packaged != null) {
        System.setProperty("jna.library.path", packaged)
        return
    }

    val os = System.getProperty("os.name").lowercase()
    val libraryDir = if (os.contains("mac")) "libgh_trend_core.dylib"
    else if (os.contains("win")) "gh_trend_core.dll"
    else "libgh_trend_core.so"

    listOf("build/native", "../build/native", "composeApp/build/native")
        .map { java.io.File(it) }
        .firstOrNull { java.io.File(it, libraryDir).exists() }
        ?.let { System.setProperty("jna.library.path", it.absolutePath) }
}

package dev.yoann.githubtrend

import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import dev.yoann.githubtrend.data.configureNativeLibraryPath
import dev.yoann.githubtrend.resources.Res
import dev.yoann.githubtrend.resources.app_name
import dev.yoann.githubtrend.resources.logo
import dev.yoann.githubtrend.ui.App
import dev.yoann.githubtrend.ui.StartScreen
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/**
 * The feed is a wide table: ask for the whole screen. The margin keeps the window
 * inside the display when no window manager maximises it (Xvfb in CI), where the
 * requested size wins over the placement.
 */
private fun screenSize(): DpSize {
    val bounds = java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment()
        .defaultScreenDevice.defaultConfiguration.bounds
    return DpSize((bounds.width - 80).dp, (bounds.height - 80).dp)
}

fun main(args: Array<String>) {
    configureNativeLibraryPath()
    val startAt = StartScreen.fromArgs(args.toList())
    application {
        Window(
            onCloseRequest = ::exitApplication,
            title = stringResource(Res.string.app_name),
            // Without this the window manager shows the JVM coffee cup.
            icon = painterResource(Res.drawable.logo),
            state = rememberWindowState(
                placement = WindowPlacement.Maximized,
                size = screenSize(),
            ),
        ) {
            App(startAt)
        }
    }
}

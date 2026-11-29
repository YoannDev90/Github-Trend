package dev.yoann.githubtrend

import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import dev.yoann.githubtrend.data.configureNativeLibraryPath
import dev.yoann.githubtrend.resources.Res
import dev.yoann.githubtrend.resources.app_name
import dev.yoann.githubtrend.resources.logo
import dev.yoann.githubtrend.ui.App
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

private fun screenSize(): DpSize {
    val bounds = java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment()
        .defaultScreenDevice.defaultConfiguration.bounds
    return DpSize(bounds.width.dp, bounds.height.dp)
}

fun main() {
    configureNativeLibraryPath()
    application {
        Window(
            onCloseRequest = ::exitApplication,
            title = stringResource(Res.string.app_name),
            // Without this the window manager shows the JVM coffee cup.
            icon = painterResource(Res.drawable.logo),
            // The feed is a wide table: start on the whole screen instead of a
            // 1240 dp island with dead space around it.
            state = rememberWindowState(size = screenSize()),
        ) {
            App()
        }
    }
}

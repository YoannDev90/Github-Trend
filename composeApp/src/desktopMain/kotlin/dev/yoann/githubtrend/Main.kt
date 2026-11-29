package dev.yoann.githubtrend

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

fun main() {
    configureNativeLibraryPath()
    application {
        Window(
            onCloseRequest = ::exitApplication,
            title = stringResource(Res.string.app_name),
            // Without this the window manager shows the JVM coffee cup.
            icon = painterResource(Res.drawable.logo),
            state = rememberWindowState(width = 1240.dp, height = 860.dp),
        ) {
            App()
        }
    }
}

package dev.yoann.githubtrend.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import dev.yoann.githubtrend.resources.Res
import dev.yoann.githubtrend.resources.close
import dev.yoann.githubtrend.resources.log_title
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.stringResource

/** How many lines the viewer asks for; a screen holds far fewer. */
private const val TAIL_LINES = 400
private const val REFRESH_MILLIS = 3_000L

/**
 * A live tail of today's log file.
 *
 * Polling beats a file watcher here: the viewer is opened when something is
 * wrong, and a three-second poll is cheap next to the rest of the app.
 */
@Composable
fun LogViewerDialog(
    path: String,
    loadTail: suspend (Int) -> String,
    onClose: () -> Unit,
) {
    var text by remember { mutableStateOf("") }
    var loaded by remember { mutableStateOf(false) }
    var pinned by remember { mutableStateOf(true) }
    val scroll = rememberScrollState()

    LaunchedEffect(path) {
        while (true) {
            val next = loadTail(TAIL_LINES)
            if (next != text) {
                text = next
                loaded = true
            }
            delay(REFRESH_MILLIS)
        }
    }

    // Follow the end of the file unless the reader scrolled back.
    LaunchedEffect(text) {
        if (pinned) scroll.animateScrollTo(scroll.maxValue)
    }

    Dialog(onDismissRequest = onClose) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 3.dp,
        ) {
            Column(
                Modifier.fillMaxWidth(0.96f).widthIn(max = 900.dp).heightIn(max = 640.dp).padding(20.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(Res.string.log_title),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = onClose) {
                        Text(stringResource(Res.string.close), style = MaterialTheme.typography.labelSmall)
                    }
                }
                if (path.isNotBlank()) {
                    Text(
                        path,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                    )
                }
                Spacer(Modifier.height(10.dp))

                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLowest,
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    border = androidx.compose.foundation.BorderStroke(
                        1.dp,
                        MaterialTheme.colorScheme.outlineVariant,
                    ),
                ) {
                    Column(
                        Modifier.padding(12.dp).verticalScroll(scroll),
                    ) {
                        Text(
                            text.ifEmpty {
                                if (loaded) "—" else "…"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    "${text.lineSequence().count { it.isNotBlank() }} lines",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }

    // Scrolling back unpins the tail until the reader returns to the bottom.
    LaunchedEffect(scroll.value, scroll.maxValue) {
        if (scroll.maxValue > 0) pinned = scroll.value >= scroll.maxValue - 4
    }
}

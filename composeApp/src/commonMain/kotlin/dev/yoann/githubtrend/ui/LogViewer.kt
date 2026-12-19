package dev.yoann.githubtrend.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import dev.yoann.githubtrend.core.LogScope
import dev.yoann.githubtrend.data.copyToClipboard
import dev.yoann.githubtrend.resources.Res
import dev.yoann.githubtrend.resources.cancel
import dev.yoann.githubtrend.resources.clear
import dev.yoann.githubtrend.resources.close
import dev.yoann.githubtrend.resources.log_clear_all
import dev.yoann.githubtrend.resources.log_clear_confirm_all
import dev.yoann.githubtrend.resources.log_clear_confirm_current
import dev.yoann.githubtrend.resources.log_clear_current
import dev.yoann.githubtrend.resources.log_clear_hint_all
import dev.yoann.githubtrend.resources.log_clear_hint_current
import dev.yoann.githubtrend.resources.log_copied
import dev.yoann.githubtrend.resources.log_copy
import dev.yoann.githubtrend.resources.log_deleted
import dev.yoann.githubtrend.resources.log_levels_all
import dev.yoann.githubtrend.resources.log_line_count
import dev.yoann.githubtrend.resources.log_pause
import dev.yoann.githubtrend.resources.log_resume
import dev.yoann.githubtrend.resources.log_title
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

private const val TAIL_LINES = 2000
private const val REFRESH_MILLIS = 2000L

/** Newest first in the chip row: the level a reader looks for first. */
private val LOG_LEVELS = listOf("error", "warn", "info", "debug", "trace")

/**
 * The log file, with the three things the old viewer had: a level filter, a
 * copy, and a delete.
 *
 * The tail refreshes itself unless the reader paused it, and follows the end of
 * the file unless the reader scrolled back. Ctrl+C copies the filtered text,
 * Ctrl+R reloads now, Escape closes.
 */
@Composable
fun LogViewerDialog(
    path: String,
    loadTail: suspend (Int, List<String>) -> String,
    clearLogs: suspend (LogScope) -> Long,
    onClose: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val focus = remember { FocusRequester() }
    val scroll = rememberScrollState()

    var text by remember { mutableStateOf("") }
    var loaded by remember { mutableStateOf(false) }
    var pinned by remember { mutableStateOf(true) }
    var live by remember { mutableStateOf(true) }
    var levels by remember { mutableStateOf<Set<String>>(emptySet()) }
    var copied by remember { mutableStateOf(false) }
    var removed by remember { mutableStateOf<Int?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    var confirmClear by remember { mutableStateOf<LogScope?>(null) }
    var reloadKey by remember { mutableStateOf(0) }

    LaunchedEffect(path, levels, live, reloadKey) {
        do {
            val next = loadTail(TAIL_LINES, levels.toList())
            if (next != text) {
                text = next
                loaded = true
            }
            if (live) delay(REFRESH_MILLIS)
        } while (live)
    }

    // Follow the end of the file unless the reader scrolled back. Waiting for
    // maxValue matters: after new text the old maximum would scroll short.
    LaunchedEffect(text, scroll.maxValue) {
        if (pinned && scroll.maxValue > 0) scroll.scrollTo(scroll.maxValue)
    }

    // Only a real drag changes the pin, not the content growing under it.
    LaunchedEffect(scroll.isScrollInProgress, scroll.value, scroll.maxValue) {
        if (scroll.isScrollInProgress && scroll.maxValue > 0) {
            pinned = scroll.value >= scroll.maxValue - 4
        }
    }

    LaunchedEffect(copied) {
        if (copied) {
            delay(1500)
            copied = false
        }
    }

    fun copyAll() {
        copyToClipboard(text)
        copied = true
    }

    fun clear(target: LogScope) {
        confirmClear = null
        removed = null
        failure = null
        scope.launch {
            runCatching { clearLogs(target) }
                .onSuccess { count -> removed = count.toInt() }
                .onFailure { failure = it.message }
            reloadKey += 1
        }
    }

    confirmClear?.let { target ->
        AlertDialog(
            onDismissRequest = { confirmClear = null },
            title = {
                Text(
                    stringResource(
                        if (target == LogScope.ALL) {
                            Res.string.log_clear_confirm_all
                        } else {
                            Res.string.log_clear_confirm_current
                        }
                    )
                )
            },
            text = {
                Text(
                    stringResource(
                        if (target == LogScope.ALL) {
                            Res.string.log_clear_hint_all
                        } else {
                            Res.string.log_clear_hint_current
                        }
                    )
                )
            },
            confirmButton = {
                TextButton(onClick = { clear(target) }) {
                    Text(stringResource(Res.string.clear))
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = null }) {
                    Text(stringResource(Res.string.cancel))
                }
            },
        )
    }

    Dialog(onDismissRequest = onClose) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 3.dp,
            modifier = Modifier
                .focusRequester(focus)
                .focusable()
                .onPreviewKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when {
                        event.key == Key.Escape -> {
                            onClose()
                            true
                        }

                        event.isCtrlPressed && event.key == Key.C -> {
                            copyAll()
                            true
                        }

                        event.isCtrlPressed && event.key == Key.R -> {
                            reloadKey += 1
                            true
                        }

                        else -> false
                    }
                },
        ) {
            LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }

            Column(
                // A dialog wraps its content, so `fillMaxWidth` alone left the
                // monospace text wrapping every sixty characters.
                Modifier.widthIn(min = 680.dp, max = 900.dp).heightIn(max = 640.dp).padding(20.dp)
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
                Spacer(Modifier.height(8.dp))

                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FilterChip(
                        selected = levels.isEmpty(),
                        onClick = { levels = emptySet() },
                        label = {
                            Text(
                                stringResource(Res.string.log_levels_all),
                                style = MaterialTheme.typography.labelSmall,
                            )
                        },
                    )
                    LOG_LEVELS.forEach { level ->
                        FilterChip(
                            selected = level in levels,
                            onClick = {
                                levels = if (level in levels) levels - level else levels + level
                            },
                            label = { Text(level, style = MaterialTheme.typography.labelSmall) },
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))

                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLowest,
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {
                    Column(Modifier.padding(12.dp).verticalScroll(scroll)) {
                        Text(
                            text.ifEmpty { if (loaded) "—" else "…" },
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        pluralStringResource(
                            Res.plurals.log_line_count,
                            text.lineSequence().count { it.isNotBlank() },
                            text.lineSequence().count { it.isNotBlank() },
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = { live = !live }) {
                        Text(
                            if (live) {
                                stringResource(Res.string.log_pause)
                            } else {
                                stringResource(Res.string.log_resume)
                            },
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = ::copyAll) {
                        Text(
                            if (copied) {
                                stringResource(Res.string.log_copied)
                            } else {
                                stringResource(Res.string.log_copy)
                            },
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                    TextButton(onClick = { confirmClear = LogScope.CURRENT }) {
                        Text(
                            stringResource(Res.string.log_clear_current),
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                    TextButton(onClick = { confirmClear = LogScope.ALL }) {
                        Text(
                            stringResource(Res.string.log_clear_all),
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    val message = failure ?: removed?.let { pluralStringResource(Res.plurals.log_deleted, it, it) }
                    message?.let {
                        Text(
                            it,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (failure != null) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }
                }
            }
        }
    }
}

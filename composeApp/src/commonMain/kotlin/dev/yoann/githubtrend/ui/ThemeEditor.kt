package dev.yoann.githubtrend.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import dev.yoann.githubtrend.core.LanguageShare
import dev.yoann.githubtrend.core.Preferences
import dev.yoann.githubtrend.resources.Res
import dev.yoann.githubtrend.resources.accent_auto
import dev.yoann.githubtrend.resources.accent_label
import dev.yoann.githubtrend.resources.close
import dev.yoann.githubtrend.resources.edit_theme
import dev.yoann.githubtrend.resources.preview_label
import dev.yoann.githubtrend.resources.appearance
import dev.yoann.githubtrend.resources.theme_black
import dev.yoann.githubtrend.resources.theme_dark
import dev.yoann.githubtrend.resources.theme_light
import dev.yoann.githubtrend.resources.theme_reset
import dev.yoann.githubtrend.resources.theme_system
import org.jetbrains.compose.resources.stringResource

/** The selection follows the accent, not Material's fixed secondary container. */
@Composable
internal fun selectedChipColors() = FilterChipDefaults.filterChipColors(
    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
    selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
)

/** Eight accents that stay legible on every layer of every palette. */
private val ACCENTS = listOf(
    "#4C9AFF", "#7C5CFF", "#E455FF", "#FF5C8A",
    "#FF7A45", "#FFB020", "#3DDC97", "#25C2C7",
)

private fun sanitiseHex(raw: String): String =
    raw.filter { it.isDigit() || it.lowercaseChar() in 'a'..'f' }.take(6).uppercase()

@Composable
fun ThemeEditorDialog(
    prefs: Preferences,
    onTheme: (String) -> Unit,
    onAccent: (String?) -> Unit,
    onClose: () -> Unit,
) {
    var hex by remember { mutableStateOf(prefs.accent?.removePrefix("#") ?: "") }
    val complete = hex.length == 6

    Dialog(onDismissRequest = onClose) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 3.dp,
        ) {
            Column(
                Modifier.fillMaxWidth(0.94f).widthIn(max = 520.dp).heightIn(max = 640.dp)
                    .padding(22.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(Res.string.edit_theme),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onClose) {
                        Text(stringResource(Res.string.close), style = MaterialTheme.typography.labelSmall)
                    }
                }

                Column(Modifier.verticalScroll(rememberScrollState())) {
                    SectionTitle(stringResource(Res.string.appearance))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ModeChip(prefs, "system", stringResource(Res.string.theme_system), onTheme)
                        ModeChip(prefs, "light", stringResource(Res.string.theme_light), onTheme)
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ModeChip(prefs, "dark", stringResource(Res.string.theme_dark), onTheme)
                        ModeChip(prefs, "black", stringResource(Res.string.theme_black), onTheme)
                    }

                    SectionTitle(stringResource(Res.string.accent_label))
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        AutoSwatch(selected = prefs.accent == null) {
                            hex = ""
                            onAccent(null)
                        }
                        ACCENTS.take(4).forEach { swatch ->
                            AccentSwatch(swatch, prefs.accent == swatch) {
                                hex = swatch.removePrefix("#")
                                onAccent(swatch)
                            }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Spacer(Modifier.size(34.dp))
                        ACCENTS.drop(4).forEach { swatch ->
                            AccentSwatch(swatch, prefs.accent == swatch) {
                                hex = swatch.removePrefix("#")
                                onAccent(swatch)
                            }
                        }
                    }

                    Spacer(Modifier.height(14.dp))
                    OutlinedTextField(
                        value = hex,
                        onValueChange = { raw ->
                            val next = sanitiseHex(raw)
                            hex = next
                            if (next.length == 6) onAccent("#$next") else if (next.isEmpty()) onAccent(null)
                        },
                        singleLine = true,
                        label = { Text(stringResource(Res.string.accent_label)) },
                        prefix = { Text("#") },
                        isError = hex.isNotEmpty() && !complete,
                        modifier = Modifier.fillMaxWidth(),
                    )

                    SectionTitle(stringResource(Res.string.preview_label))
                    ThemePreview(prefs.theme, prefs.accent)

                    Spacer(Modifier.height(18.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = {
                            hex = ""
                            onAccent(null)
                        }) {
                            Text(stringResource(Res.string.theme_reset), style = MaterialTheme.typography.labelMedium)
                        }
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick = onClose) {
                            Text(stringResource(Res.string.close), style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ModeChip(
    prefs: Preferences,
    mode: String,
    label: String,
    onTheme: (String) -> Unit,
) {
    FilterChip(
        selected = prefs.theme == mode,
        onClick = { onTheme(mode) },
        label = { Text(label, style = MaterialTheme.typography.labelSmall) },
        colors = selectedChipColors(),
    )
}

@Composable
private fun AccentSwatch(hex: String, selected: Boolean, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Box(
        Modifier.size(34.dp).background(parseHexColor(hex) ?: scheme.primary, CircleShape)
            .border(if (selected) 3.dp else 1.dp, if (selected) scheme.onSurface else scheme.outlineVariant, CircleShape)
            .clickable(onClick = onClick)
    )
}

/** The "no accent" choice: the theme's own colour, with a small dash across it. */
@Composable
private fun AutoSwatch(selected: Boolean, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Box(
        Modifier.size(34.dp)
            .background(scheme.surfaceVariant, CircleShape)
            .border(if (selected) 3.dp else 1.dp, if (selected) scheme.onSurface else scheme.outlineVariant, CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            stringResource(Res.string.accent_auto),
            style = MaterialTheme.typography.labelSmall,
            color = scheme.onSurfaceVariant,
        )
    }
}

/** A miniature of the feed, rendered with the palette being edited. */
@Composable
private fun ThemePreview(mode: String, accent: String?) {
    GithubTrendTheme(mode = mode, accent = accent) {
        val scheme = MaterialTheme.colorScheme
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = scheme.background,
            border = androidx.compose.foundation.BorderStroke(1.dp, scheme.outlineVariant),
        ) {
            Column(Modifier.fillMaxWidth().padding(14.dp)) {
                Text(
                    "obra / superpowers",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    "An agentic skills framework",
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                LanguageBar(
                    shares = listOf(
                        LanguageShare("Shell", "#89E051", 52.0, 319_471u),
                        LanguageShare("JavaScript", "#F1E05A", 31.0, 196_811u),
                        LanguageShare("Python", "#3572A5", 17.0, 107_000u),
                    ),
                    colors = emptyMap(),
                    height = 6,
                )
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = scheme.surfaceVariant,
                        contentColor = scheme.onSurfaceVariant,
                    ) {
                        Text(
                            "MIT",
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Text(
                        "328.9k",
                        style = MaterialTheme.typography.labelMedium,
                        color = scheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        "+809",
                        style = MaterialTheme.typography.labelMedium,
                        color = scheme.secondary,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.weight(1f))
                    Surface(
                        shape = RoundedCornerShape(9.dp),
                        color = scheme.primary,
                        contentColor = scheme.onPrimary,
                    ) {
                        Text(
                            "Refresh",
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        )
                    }
                }
            }
        }
    }
}

package dev.yoann.githubtrend.ui

import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import dev.yoann.githubtrend.core.CacheStats
import dev.yoann.githubtrend.core.CacheTable
import dev.yoann.githubtrend.core.Preferences
import dev.yoann.githubtrend.resources.Res
import dev.yoann.githubtrend.resources.about
import dev.yoann.githubtrend.resources.appearance
import dev.yoann.githubtrend.resources.auto_refresh
import dev.yoann.githubtrend.resources.cache
import dev.yoann.githubtrend.resources.cache_colors
import dev.yoann.githubtrend.resources.cache_details
import dev.yoann.githubtrend.resources.cache_entries
import dev.yoann.githubtrend.resources.cache_images
import dev.yoann.githubtrend.resources.cache_trending
import dev.yoann.githubtrend.resources.cache_size
import dev.yoann.githubtrend.resources.clear
import dev.yoann.githubtrend.resources.close
import dev.yoann.githubtrend.resources.remember_period
import dev.yoann.githubtrend.resources.remember_period_hint
import dev.yoann.githubtrend.resources.settings
import dev.yoann.githubtrend.resources.edit_theme
import dev.yoann.githubtrend.resources.theme_black
import dev.yoann.githubtrend.resources.theme_dark
import dev.yoann.githubtrend.resources.theme_light
import dev.yoann.githubtrend.resources.theme_system
import dev.yoann.githubtrend.resources.version
import org.jetbrains.compose.resources.stringResource

private val intervals = listOf(5, 15, 30, 60)

@Composable
fun SettingsDialog(
    prefs: Preferences,
    stats: CacheStats?,
    appVersion: String,
    onTheme: (String) -> Unit,
    onAccent: (String?) -> Unit,
    onAutoRefresh: (Boolean) -> Unit,
    onAutoRefreshMinutes: (Int) -> Unit,
    onRememberPeriod: (Boolean) -> Unit,
    onClearCache: (CacheTable) -> Unit,
    onClose: () -> Unit,
) {
    var showThemeEditor by remember { mutableStateOf(false) }

    if (showThemeEditor) {
        ThemeEditorDialog(
            prefs = prefs,
            onTheme = onTheme,
            onAccent = onAccent,
            onClose = { showThemeEditor = false },
        )
    }

    Dialog(onDismissRequest = onClose) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 3.dp,
        ) {
            Column(
                Modifier.fillMaxWidth(0.92f).widthIn(max = 460.dp).heightIn(max = 620.dp).padding(22.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(Res.string.settings),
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
                        ThemeChip(prefs.theme == "system", stringResource(Res.string.theme_system)) { onTheme("system") }
                        ThemeChip(prefs.theme == "light", stringResource(Res.string.theme_light)) { onTheme("light") }
                        ThemeChip(prefs.theme == "dark", stringResource(Res.string.theme_dark)) { onTheme("dark") }
                        ThemeChip(prefs.theme == "black", stringResource(Res.string.theme_black)) { onTheme("black") }
                    }
                    Spacer(Modifier.height(8.dp))
                    TextButton(
                        onClick = { showThemeEditor = true },
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
                    ) {
                        Text(stringResource(Res.string.edit_theme), style = MaterialTheme.typography.labelMedium)
                    }

                    SectionTitle(stringResource(Res.string.auto_refresh))
                    SwitchRow(
                        label = stringResource(Res.string.auto_refresh),
                        checked = prefs.autoRefresh,
                        onChange = onAutoRefresh,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        intervals.forEach { minutes ->
                            ThemeChip(
                                selected = prefs.autoRefreshMinutes.toInt() == minutes,
                                label = "$minutes min",
                            ) { onAutoRefreshMinutes(minutes) }
                        }
                    }

                    SwitchRow(
                        label = stringResource(Res.string.remember_period),
                        hint = stringResource(Res.string.remember_period_hint),
                        checked = prefs.rememberPeriod,
                        onChange = onRememberPeriod,
                    )

                    SectionTitle(stringResource(Res.string.cache))
                    CacheRow(stringResource(Res.string.cache_trending), stats?.trendingEntries) {
                        onClearCache(CacheTable.TRENDING)
                    }
                    CacheRow(stringResource(Res.string.cache_colors), stats?.colorsEntries) {
                        onClearCache(CacheTable.COLORS)
                    }
                    CacheRow(stringResource(Res.string.cache_details), stats?.repositoryDetailsEntries) {
                        onClearCache(CacheTable.REPOSITORY_DETAILS)
                    }
                    CacheRow(stringResource(Res.string.cache_images), stats?.imageEntries) {
                        onClearCache(CacheTable.IMAGES)
                    }
                    Spacer(Modifier.height(6.dp))
                    stats?.let {
                        Text(
                            stringResource(Res.string.cache_size, formatBytes(it.databaseSizeBytes)),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    HorizontalDivider(Modifier.padding(vertical = 14.dp))

                    SectionTitle(stringResource(Res.string.about))
                    Text(
                        stringResource(Res.string.version, appVersion),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
internal fun SectionTitle(text: String) {
    Spacer(Modifier.height(16.dp))
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(bottom = 6.dp),
    )
}

@Composable
private fun ThemeChip(selected: Boolean, label: String, onClick: () -> Unit) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label, style = MaterialTheme.typography.labelSmall) },
        modifier = Modifier.height(32.dp),
    )
}

@Composable
private fun SwitchRow(
    label: String,
    hint: String? = null,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            if (hint != null) {
                Text(
                    hint,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun CacheRow(label: String, entries: ULong?, onClear: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 1.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
        if (entries != null) {
            Text(
                stringResource(Res.string.cache_entries, entries.toInt()),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.width(8.dp))
        }
        TextButton(onClick = onClear, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp)) {
            Text(stringResource(Res.string.clear), style = MaterialTheme.typography.labelSmall)
        }
    }
}

private fun formatBytes(bytes: ULong): String {
    val value = bytes.toLong()
    return when {
        value >= 1_048_576 -> "${value / 104_858L / 10}.${value % 1_048_576 * 10 / 1_048_576} MB"
        value >= 1024 -> "${value / 1024} KB"
        else -> "$value B"
    }
}

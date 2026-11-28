package dev.yoann.githubtrend.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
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
import dev.yoann.githubtrend.core.CoreInfo
import dev.yoann.githubtrend.core.Preferences
import dev.yoann.githubtrend.resources.Res
import dev.yoann.githubtrend.resources.about
import dev.yoann.githubtrend.resources.appearance
import dev.yoann.githubtrend.resources.auto_refresh
import dev.yoann.githubtrend.resources.cache
import dev.yoann.githubtrend.resources.cache_colors
import dev.yoann.githubtrend.resources.cache_details
import dev.yoann.githubtrend.resources.cache_images
import dev.yoann.githubtrend.resources.cache_size
import dev.yoann.githubtrend.resources.cache_trending
import dev.yoann.githubtrend.resources.cache_ttl
import dev.yoann.githubtrend.resources.clear
import dev.yoann.githubtrend.resources.close
import dev.yoann.githubtrend.resources.data_dir
import dev.yoann.githubtrend.resources.database_label
import dev.yoann.githubtrend.resources.density
import dev.yoann.githubtrend.resources.density_comfortable
import dev.yoann.githubtrend.resources.density_compact
import dev.yoann.githubtrend.resources.details_ttl
import dev.yoann.githubtrend.resources.edit_theme
import dev.yoann.githubtrend.resources.enrichment
import dev.yoann.githubtrend.resources.enrichment_hint
import dev.yoann.githubtrend.resources.feed_section
import dev.yoann.githubtrend.resources.log_level
import dev.yoann.githubtrend.resources.logs
import dev.yoann.githubtrend.resources.network
import dev.yoann.githubtrend.resources.off
import dev.yoann.githubtrend.resources.paths
import dev.yoann.githubtrend.resources.remember_period
import dev.yoann.githubtrend.resources.remember_period_hint
import dev.yoann.githubtrend.resources.retries
import dev.yoann.githubtrend.resources.settings
import dev.yoann.githubtrend.resources.show_avatars
import dev.yoann.githubtrend.resources.show_language_mix
import dev.yoann.githubtrend.resources.theme_black
import dev.yoann.githubtrend.resources.theme_dark
import dev.yoann.githubtrend.resources.theme_light
import dev.yoann.githubtrend.resources.theme_system
import dev.yoann.githubtrend.resources.timeout
import dev.yoann.githubtrend.resources.trending_ttl
import dev.yoann.githubtrend.resources.version
import dev.yoann.githubtrend.resources.view_log
import org.jetbrains.compose.resources.stringResource

private val intervals = listOf(5, 15, 30, 60)
private val enrichmentSteps = listOf(0u, 10u, 20u, 30u, 40u)
private val trendingHours = listOf(1u, 3u, 6u, 24u)
private val detailsHours = listOf(1u, 6u, 24u, 72u)
private val timeouts = listOf(10u, 20u, 45u, 60u)
private val retries = listOf(0u, 1u, 2u, 3u)
private val levels = listOf("error", "warn", "info", "debug", "trace")

/**
 * Everything the core can be tuned to, in one place.
 *
 * Edits go out as a whole [Preferences] copy: the core validates the result and
 * answers with what it actually stored, which the store then displays.
 */
@Composable
fun SettingsDialog(
    prefs: Preferences,
    stats: CacheStats?,
    info: CoreInfo?,
    appVersion: String,
    onChange: (Preferences) -> Unit,
    onClearCache: (CacheTable) -> Unit,
    logTail: suspend (Int) -> String,
    onClose: () -> Unit,
) {
    var showThemeEditor by remember { mutableStateOf(false) }
    var showLog by remember { mutableStateOf(false) }

    if (showThemeEditor) {
        ThemeEditorDialog(
            prefs = prefs,
            onTheme = { theme -> onChange(prefs.copy(theme = theme)) },
            onAccent = { hex -> onChange(prefs.copy(accent = hex)) },
            onClose = { showThemeEditor = false },
        )
    }

    if (showLog) {
        LogViewerDialog(
            path = info?.logFile.orEmpty(),
            loadTail = logTail,
            onClose = { showLog = false },
        )
    }

    Dialog(onDismissRequest = onClose) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 3.dp,
        ) {
            Column(
                Modifier.fillMaxWidth(0.94f).widthIn(max = 520.dp).heightIn(max = 740.dp)
                    .padding(22.dp)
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
                    AppearanceSection(prefs, onChange) { showThemeEditor = true }
                    FeedSection(prefs, onChange)
                    LogSection(prefs, info, onChange) { showLog = true }
                    CacheSection(prefs, stats, onChange, onClearCache)
                    NetworkSection(prefs, onChange)

                    HorizontalDivider(Modifier.padding(vertical = 14.dp))

                    SectionTitle(stringResource(Res.string.about))
                    Text(
                        stringResource(Res.string.version, appVersion),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(10.dp))
                    SectionTitle(stringResource(Res.string.paths))
                    info?.let { paths ->
                        MonoLine(stringResource(Res.string.database_label), paths.databasePath)
                        MonoLine(stringResource(Res.string.data_dir), paths.dataDir)
                    }
                    Spacer(Modifier.height(8.dp))
                }
            }
        }
    }
}

@Composable
private fun AppearanceSection(
    prefs: Preferences,
    onChange: (Preferences) -> Unit,
    onEditTheme: () -> Unit,
) {
    SectionTitle(stringResource(Res.string.appearance))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ChoiceChip(prefs.theme == "system", stringResource(Res.string.theme_system)) {
            onChange(prefs.copy(theme = "system"))
        }
        ChoiceChip(prefs.theme == "light", stringResource(Res.string.theme_light)) {
            onChange(prefs.copy(theme = "light"))
        }
        ChoiceChip(prefs.theme == "dark", stringResource(Res.string.theme_dark)) {
            onChange(prefs.copy(theme = "dark"))
        }
        ChoiceChip(prefs.theme == "black", stringResource(Res.string.theme_black)) {
            onChange(prefs.copy(theme = "black"))
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        TextButton(
            onClick = onEditTheme,
            contentPadding = PaddingValues(horizontal = 0.dp, vertical = 0.dp),
        ) {
            Text(stringResource(Res.string.edit_theme), style = MaterialTheme.typography.labelMedium)
        }
        Spacer(Modifier.weight(1f))
        Text(
            stringResource(Res.string.density),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.width(10.dp))
        ChoiceChip(prefs.density == "comfortable", stringResource(Res.string.density_comfortable)) {
            onChange(prefs.copy(density = "comfortable"))
        }
        Spacer(Modifier.width(6.dp))
        ChoiceChip(prefs.density == "compact", stringResource(Res.string.density_compact)) {
            onChange(prefs.copy(density = "compact"))
        }
    }
    SwitchRow(
        label = stringResource(Res.string.show_avatars),
        checked = prefs.showAvatars,
        onChange = { onChange(prefs.copy(showAvatars = it)) },
    )
    SwitchRow(
        label = stringResource(Res.string.show_language_mix),
        checked = prefs.showLanguageMix,
        onChange = { onChange(prefs.copy(showLanguageMix = it)) },
    )
}

@Composable
private fun FeedSection(prefs: Preferences, onChange: (Preferences) -> Unit) {
    SectionTitle(stringResource(Res.string.feed_section))
    SwitchRow(
        label = stringResource(Res.string.auto_refresh),
        checked = prefs.autoRefresh,
        onChange = { onChange(prefs.copy(autoRefresh = it)) },
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        intervals.forEach { minutes ->
            ChoiceChip(prefs.autoRefreshMinutes.toInt() == minutes, "$minutes min") {
                onChange(prefs.copy(autoRefreshMinutes = minutes.toUInt()))
            }
        }
    }
    SwitchRow(
        label = stringResource(Res.string.remember_period),
        hint = stringResource(Res.string.remember_period_hint),
        checked = prefs.rememberPeriod,
        onChange = { onChange(prefs.copy(rememberPeriod = it)) },
    )
    Spacer(Modifier.height(10.dp))
    SectionTitle(stringResource(Res.string.enrichment))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        enrichmentSteps.forEach { step ->
            val label = if (step == 0u) stringResource(Res.string.off) else step.toString()
            ChoiceChip(prefs.enrichmentLimit == step, label) {
                onChange(prefs.copy(enrichmentLimit = step))
            }
        }
    }
    Text(
        stringResource(Res.string.enrichment_hint),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun CacheSection(
    prefs: Preferences,
    stats: CacheStats?,
    onChange: (Preferences) -> Unit,
    onClearCache: (CacheTable) -> Unit,
) {
    SectionTitle(stringResource(Res.string.cache))
    Text(
        stringResource(Res.string.cache_ttl),
        style = MaterialTheme.typography.bodyMedium,
    )
    Spacer(Modifier.height(6.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val hours = withCurrent(trendingHours, prefs.trendingCacheHours)
        hours.forEach { value ->
            ChoiceChip(prefs.trendingCacheHours == value, "$value h") {
                onChange(prefs.copy(trendingCacheHours = value))
            }
        }
    }
    Spacer(Modifier.height(6.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val hours = withCurrent(detailsHours, prefs.detailsCacheHours)
        hours.forEach { value ->
            ChoiceChip(prefs.detailsCacheHours == value, "$value h") {
                onChange(prefs.copy(detailsCacheHours = value))
            }
        }
    }
    Spacer(Modifier.height(12.dp))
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
    stats?.let {
        Spacer(Modifier.height(6.dp))
        Text(
            stringResource(Res.string.cache_size, formatBytes(it.databaseSizeBytes)),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun NetworkSection(prefs: Preferences, onChange: (Preferences) -> Unit) {
    SectionTitle(stringResource(Res.string.network))
    Text(stringResource(Res.string.timeout), style = MaterialTheme.typography.bodyMedium)
    Spacer(Modifier.height(6.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val options = withCurrent(timeouts, prefs.requestTimeoutSeconds)
        options.forEach { value ->
            ChoiceChip(prefs.requestTimeoutSeconds == value, "$value s") {
                onChange(prefs.copy(requestTimeoutSeconds = value))
            }
        }
    }
    Spacer(Modifier.height(10.dp))
    Text(stringResource(Res.string.retries), style = MaterialTheme.typography.bodyMedium)
    Spacer(Modifier.height(6.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val options = withCurrent(retries, prefs.maxRetries)
        options.forEach { value ->
            ChoiceChip(prefs.maxRetries == value, value.toString()) {
                onChange(prefs.copy(maxRetries = value))
            }
        }
    }
}

@Composable
private fun LogSection(
    prefs: Preferences,
    info: CoreInfo?,
    onChange: (Preferences) -> Unit,
    onViewLog: () -> Unit,
) {
    SectionTitle(stringResource(Res.string.logs))
    Text(stringResource(Res.string.log_level), style = MaterialTheme.typography.bodyMedium)
    Spacer(Modifier.height(6.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        levels.forEach { level ->
            ChoiceChip(prefs.logLevel == level, level) {
                onChange(prefs.copy(logLevel = level))
            }
        }
    }
    Spacer(Modifier.height(8.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            info?.logFile?.takeIf { it.isNotBlank() }?.let { MonoLine(stringResource(Res.string.logs), it) }
        }
        TextButton(onClick = onViewLog) {
            Text(stringResource(Res.string.view_log), style = MaterialTheme.typography.labelMedium)
        }
    }
}

/// Keeps the stored value selectable even when it is not one of the presets,
/// so a value written by an older build still shows where it stands.
private fun <T> withCurrent(presets: List<T>, current: T): List<T> =
    (presets + current).distinct().sortedWith(compareBy { it.toString().length })

@Composable
internal fun SectionTitle(text: String) {
    Spacer(Modifier.height(16.dp))
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        fontWeight = FontWeight.SemiBold,
    )
    Spacer(Modifier.height(8.dp))
}

@Composable
internal fun ChoiceChip(selected: Boolean, label: String, onClick: () -> Unit) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label, style = MaterialTheme.typography.labelSmall) },
        colors = selectedChipColors(),
    )
}

@Composable
private fun SwitchRow(
    label: String,
    hint: String? = null,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            hint?.let {
                Text(
                    it,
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
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
        Text(
            entries?.toString() ?: "—",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.width(10.dp))
        TextButton(onClick = onClear, contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)) {
            Text(stringResource(Res.string.clear), style = MaterialTheme.typography.labelSmall)
        }
    }
}

/// A label and a path, the path wrapped so a long directory stays readable.
@Composable
internal fun MonoLine(label: String, value: String) {
    Column(Modifier.padding(vertical = 2.dp)) {
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            value,
            style = MaterialTheme.typography.bodySmall,
            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
        )
    }
}

private fun formatBytes(bytes: ULong): String {
    val units = listOf("B", "KB", "MB", "GB")
    var value = bytes.toDouble()
    var unit = 0
    while (value >= 1024 && unit < units.lastIndex) {
        value /= 1024
        unit++
    }
    val rounded = kotlin.math.round(value * 10) / 10
    return "$rounded ${units[unit]}"
}

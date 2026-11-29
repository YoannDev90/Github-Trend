package dev.yoann.githubtrend.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.yoann.githubtrend.data.platformDescription
import dev.yoann.githubtrend.data.readTextFile
import dev.yoann.githubtrend.data.saveTextFile
import dev.yoann.githubtrend.core.CacheStats
import dev.yoann.githubtrend.core.CacheTable
import dev.yoann.githubtrend.core.CoreInfo
import dev.yoann.githubtrend.core.LogScope
import dev.yoann.githubtrend.core.Preferences
import dev.yoann.githubtrend.resources.Res
import dev.yoann.githubtrend.resources.about
import dev.yoann.githubtrend.resources.appearance
import dev.yoann.githubtrend.resources.auto_refresh
import dev.yoann.githubtrend.resources.back
import dev.yoann.githubtrend.resources.backup
import dev.yoann.githubtrend.resources.backup_export
import dev.yoann.githubtrend.resources.backup_hint
import dev.yoann.githubtrend.resources.backup_import
import dev.yoann.githubtrend.resources.backup_saved
import dev.yoann.githubtrend.resources.backup_loaded
import dev.yoann.githubtrend.resources.cache
import dev.yoann.githubtrend.resources.cache_colors
import dev.yoann.githubtrend.resources.cache_details
import dev.yoann.githubtrend.resources.cache_size
import dev.yoann.githubtrend.resources.cache_trending
import dev.yoann.githubtrend.resources.cache_ttl
import dev.yoann.githubtrend.resources.clear
import dev.yoann.githubtrend.resources.confirm_unstar
import dev.yoann.githubtrend.resources.confirm_unwatch
import dev.yoann.githubtrend.resources.show_banners
import dev.yoann.githubtrend.resources.show_banners_hint
import dev.yoann.githubtrend.resources.show_topics
import dev.yoann.githubtrend.resources.show_topics_hint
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
import kotlinx.coroutines.launch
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

/** Below this width the sections stack; above it they pair up. */
private val twoColumnWidth = 980.dp

internal fun settingsColumnCount(width: Dp): Int = if (width >= twoColumnWidth) 2 else 1

/**
 * Settings as a page, not an overlay.
 *
 * The dialog had to scroll inside a 520 dp box, which made a dozen sections feel
 * cramped and hid half of them. A page uses the window: two columns of cards
 * when there is room, a single centred column on narrower windows, and the back
 * arrow in the header instead of a Close link.
 */
@Composable
fun SettingsPage(
    prefs: Preferences,
    stats: CacheStats?,
    info: CoreInfo?,
    appVersion: String,
    onChange: (Preferences) -> Unit,
    onClearCache: (CacheTable) -> Unit,
    logTail: suspend (Int, List<String>) -> String,
    onClearLogs: suspend (LogScope) -> Long,
    onExportPreferences: suspend () -> String,
    onImportPreferences: suspend (String) -> Preferences,
    onBack: () -> Unit,
    startAt: StartScreen = StartScreen.Feed,
) {
    var showThemeEditor by remember { mutableStateOf(startAt == StartScreen.ThemeEditor) }
    var showLog by remember { mutableStateOf(startAt == StartScreen.Log) }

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
            clearLogs = onClearLogs,
            onClose = { showLog = false },
        )
    }

    val appearance: @Composable () -> Unit = {
        SettingsCard(stringResource(Res.string.appearance)) {
            AppearanceBody(prefs, onChange) { showThemeEditor = true }
        }
    }
    val feed: @Composable () -> Unit = {
        SettingsCard(stringResource(Res.string.feed_section)) {
            FeedBody(prefs, onChange)
        }
    }
    val logs: @Composable () -> Unit = {
        SettingsCard(stringResource(Res.string.logs)) {
            LogBody(prefs, info, onChange) { showLog = true }
        }
    }
    val cache: @Composable () -> Unit = {
        SettingsCard(stringResource(Res.string.cache)) {
            CacheBody(prefs, stats, onChange, onClearCache)
        }
    }
    val backup: @Composable () -> Unit = {
        SettingsCard(stringResource(Res.string.backup)) {
            BackupBody(onExportPreferences, onImportPreferences)
        }
    }
    val network: @Composable () -> Unit = {
        SettingsCard(stringResource(Res.string.network)) {
            NetworkBody(prefs, onChange)
        }
    }
    val about: @Composable () -> Unit = {
        SettingsCard(stringResource(Res.string.about)) {
            AboutBody(info, appVersion)
        }
    }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        SettingsHeader(appVersion, onBack)
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

        BoxWithConstraints(Modifier.fillMaxSize()) {
            val columns = settingsColumnCount(maxWidth)
            val scroll = rememberScrollState()

            Row(
                Modifier.fillMaxSize().verticalScroll(scroll)
                    .padding(horizontal = 24.dp, vertical = 20.dp),
                horizontalArrangement = Arrangement.Center,
            ) {
                if (columns == 1) {
                    Column(
                        Modifier.widthIn(max = 720.dp).fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        appearance(); feed(); logs(); cache(); backup(); network(); about()
                    }
                } else {
                    Row(
                        Modifier.widthIn(max = 1120.dp).fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(20.dp),
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                            appearance(); feed(); backup(); network()
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                            logs(); cache(); about()
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsHeader(appVersion: String, onBack: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(start = 18.dp, end = 22.dp, top = 14.dp, bottom = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(34.dp)
                .clip(RoundedCornerShape(10.dp))
                .clickable(onClick = onBack),
            contentAlignment = Alignment.Center,
        ) {
            GlyphBack(MaterialTheme.colorScheme.onSurface, Modifier.size(17.dp))
        }
        Spacer(Modifier.width(14.dp))
        Column {
            Text(
                stringResource(Res.string.settings),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                stringResource(Res.string.version, appVersion),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.weight(1f))
        TextButton(onClick = onBack) {
            Text(stringResource(Res.string.back), style = MaterialTheme.typography.labelMedium)
        }
    }
}

/// One block of settings: a titled card, so the page reads as a set of groups.
@Composable
private fun SettingsCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 18.dp)) {
            Text(
                title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(14.dp))
            content()
        }
    }
}

@Composable
private fun AppearanceBody(
    prefs: Preferences,
    onChange: (Preferences) -> Unit,
    onEditTheme: () -> Unit,
) {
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
    Spacer(Modifier.height(12.dp))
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
private fun FeedBody(prefs: Preferences, onChange: (Preferences) -> Unit) {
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
    SwitchRow(
        label = stringResource(Res.string.show_banners),
        hint = stringResource(Res.string.show_banners_hint),
        checked = prefs.showBanners,
        onChange = { onChange(prefs.copy(showBanners = it)) },
    )
    SwitchRow(
        label = stringResource(Res.string.show_topics),
        hint = stringResource(Res.string.show_topics_hint),
        checked = prefs.showTopics,
        onChange = { onChange(prefs.copy(showTopics = it)) },
    )
    SwitchRow(
        label = stringResource(Res.string.confirm_unstar),
        checked = prefs.confirmUnstar,
        onChange = { onChange(prefs.copy(confirmUnstar = it)) },
    )
    SwitchRow(
        label = stringResource(Res.string.confirm_unwatch),
        checked = prefs.confirmUnwatch,
        onChange = { onChange(prefs.copy(confirmUnwatch = it)) },
    )
    SubLabel(stringResource(Res.string.enrichment))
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

/**
 * Export and import of the settings file.
 *
 * The outcome stays next to the buttons rather than in a snackbar: it names the
 * path that was written, which is what the user needs to move the file.
 */
@Composable
private fun BackupBody(
    onExport: suspend () -> String,
    onImport: suspend (String) -> Preferences,
) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var savedPath by remember { mutableStateOf<String?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    var restored by remember { mutableStateOf(false) }

    fun reset() {
        savedPath = null
        failure = null
        restored = false
    }

    Text(
        stringResource(Res.string.backup_hint),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(Modifier.height(10.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        TextButton(
            onClick = {
                if (busy) return@TextButton
                busy = true
                reset()
                scope.launch {
                    runCatching {
                        val json = onExport()
                        saveTextFile("github-trend-preferences.json", json)
                    }.onSuccess { path -> savedPath = path }
                        .onFailure { failure = it.message }
                    busy = false
                }
            },
            enabled = !busy,
            contentPadding = PaddingValues(horizontal = 0.dp, vertical = 0.dp),
        ) {
            Text(stringResource(Res.string.backup_export), style = MaterialTheme.typography.labelMedium)
        }
        TextButton(
            onClick = {
                if (busy) return@TextButton
                busy = true
                reset()
                scope.launch {
                    runCatching {
                        val text = readTextFile()
                        if (text == null) false else {
                            onImport(text)
                            true
                        }
                    }.onSuccess { applied -> restored = applied }
                        .onFailure { failure = it.message }
                    busy = false
                }
            },
            enabled = !busy,
            contentPadding = PaddingValues(horizontal = 0.dp, vertical = 0.dp),
        ) {
            Text(stringResource(Res.string.backup_import), style = MaterialTheme.typography.labelMedium)
        }
    }

    val message = failure
        ?: savedPath?.let { stringResource(Res.string.backup_saved, it) }
        ?: if (restored) stringResource(Res.string.backup_loaded) else null
    message?.let { text ->
        Spacer(Modifier.height(6.dp))
        Text(
            text,
            style = MaterialTheme.typography.labelSmall,
            color = if (failure != null) {
                MaterialTheme.colorScheme.error
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
        )
    }
}

@Composable
private fun LogBody(
    prefs: Preferences,
    info: CoreInfo?,
    onChange: (Preferences) -> Unit,
    onViewLog: () -> Unit,
) {
    SubLabel(stringResource(Res.string.log_level))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        levels.forEach { level ->
            ChoiceChip(prefs.logLevel == level, level) {
                onChange(prefs.copy(logLevel = level))
            }
        }
    }
    Spacer(Modifier.height(12.dp))
    SubLabel(stringResource(Res.string.logs))
    Text(
        info?.logFile?.takeIf { it.isNotBlank() } ?: "—",
        style = MaterialTheme.typography.labelSmall,
        fontFamily = FontFamily.Monospace,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(Modifier.height(8.dp))
    TextButton(
        onClick = onViewLog,
        contentPadding = PaddingValues(horizontal = 0.dp, vertical = 0.dp),
    ) {
        Text(stringResource(Res.string.view_log), style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
private fun CacheBody(
    prefs: Preferences,
    stats: CacheStats?,
    onChange: (Preferences) -> Unit,
    onClearCache: (CacheTable) -> Unit,
) {
    SubLabel(stringResource(Res.string.cache_ttl))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        withCurrent(trendingHours, prefs.trendingCacheHours).forEach { value ->
            ChoiceChip(prefs.trendingCacheHours == value, "$value h") {
                onChange(prefs.copy(trendingCacheHours = value))
            }
        }
    }
    Spacer(Modifier.height(6.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        withCurrent(detailsHours, prefs.detailsCacheHours).forEach { value ->
            ChoiceChip(prefs.detailsCacheHours == value, "$value h") {
                onChange(prefs.copy(detailsCacheHours = value))
            }
        }
    }
    Spacer(Modifier.height(14.dp))
    CacheRow(stringResource(Res.string.cache_trending), stats?.trendingEntries) {
        onClearCache(CacheTable.TRENDING)
    }
    CacheRow(stringResource(Res.string.cache_colors), stats?.colorsEntries) {
        onClearCache(CacheTable.COLORS)
    }
    CacheRow(stringResource(Res.string.cache_details), stats?.repositoryDetailsEntries) {
        onClearCache(CacheTable.REPOSITORY_DETAILS)
    }
    stats?.let {
        Text(
            stringResource(Res.string.cache_size, formatBytes(it.databaseSizeBytes)),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 6.dp),
        )
    }
}

@Composable
private fun NetworkBody(prefs: Preferences, onChange: (Preferences) -> Unit) {
    SubLabel(stringResource(Res.string.timeout))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        withCurrent(timeouts, prefs.requestTimeoutSeconds).forEach { value ->
            ChoiceChip(prefs.requestTimeoutSeconds == value, "$value s") {
                onChange(prefs.copy(requestTimeoutSeconds = value))
            }
        }
    }
    Spacer(Modifier.height(12.dp))
    SubLabel(stringResource(Res.string.retries))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        withCurrent(retries, prefs.maxRetries).forEach { value ->
            ChoiceChip(prefs.maxRetries == value, value.toString()) {
                onChange(prefs.copy(maxRetries = value))
            }
        }
    }
}

/** Where the project lives: the three pages a user actually opens. */
private val PROJECT_LINKS = listOf(
    "GitHub" to "https://github.com/YoannDev90/Github-Trend",
    "Issues" to "https://github.com/YoannDev90/Github-Trend/issues",
    "Releases" to "https://github.com/YoannDev90/Github-Trend/releases",
)

@Composable
private fun AboutBody(info: CoreInfo?, appVersion: String) {
    val uriHandler = LocalUriHandler.current
    Text(
        stringResource(Res.string.version, appVersion),
        style = MaterialTheme.typography.bodySmall,
    )
    Text(
        platformDescription(),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(Modifier.height(10.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        PROJECT_LINKS.forEach { (label, url) ->
            TextButton(
                onClick = { uriHandler.openUri(url) },
                contentPadding = PaddingValues(horizontal = 0.dp, vertical = 0.dp),
            ) {
                Text(label, style = MaterialTheme.typography.labelMedium)
            }
        }
    }
    info?.let { paths ->
        Spacer(Modifier.height(10.dp))
        SubLabel(stringResource(Res.string.paths))
        MonoLine(stringResource(Res.string.database_label), paths.databasePath)
        MonoLine(stringResource(Res.string.data_dir), paths.dataDir)
    }
}

/// Keeps the stored value selectable even when it is not one of the presets,
/// so a value written by an older build still shows where it stands.
private fun <T> withCurrent(presets: List<T>, current: T): List<T> = (presets + current).distinct()

@Composable
internal fun SubLabel(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        fontWeight = FontWeight.SemiBold,
    )
    Spacer(Modifier.height(8.dp))
}

/// Sub-heading inside a dialog, where it needs its own breathing room.
@Composable
internal fun SectionTitle(text: String) {
    Spacer(Modifier.height(16.dp))
    SubLabel(text)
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
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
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
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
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
            fontFamily = FontFamily.Monospace,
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

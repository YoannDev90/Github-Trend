package dev.yoann.githubtrend.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import dev.yoann.githubtrend.core.DataSource
import dev.yoann.githubtrend.core.Preferences
import dev.yoann.githubtrend.core.RepoFacts
import dev.yoann.githubtrend.core.TrendingRepo
import dev.yoann.githubtrend.resources.Res
import dev.yoann.githubtrend.resources.all_languages
import dev.yoann.githubtrend.resources.empty_body
import dev.yoann.githubtrend.resources.empty_title
import dev.yoann.githubtrend.resources.show_language_feed
import dev.yoann.githubtrend.resources.error_title
import dev.yoann.githubtrend.resources.filter_languages
import dev.yoann.githubtrend.resources.hidden_count
import dev.yoann.githubtrend.resources.languages
import dev.yoann.githubtrend.resources.logo
import dev.yoann.githubtrend.resources.no_results
import dev.yoann.githubtrend.resources.open
import dev.yoann.githubtrend.resources.period
import dev.yoann.githubtrend.resources.quota_exhausted
import dev.yoann.githubtrend.resources.range_all
import dev.yoann.githubtrend.resources.range_month
import dev.yoann.githubtrend.resources.range_today
import dev.yoann.githubtrend.resources.range_week
import dev.yoann.githubtrend.resources.refresh
import dev.yoann.githubtrend.resources.repo_count
import dev.yoann.githubtrend.resources.restore
import dev.yoann.githubtrend.resources.retry
import dev.yoann.githubtrend.resources.search_placeholder
import dev.yoann.githubtrend.resources.sign_in
import dev.yoann.githubtrend.resources.source_cache
import dev.yoann.githubtrend.resources.source_network
import dev.yoann.githubtrend.resources.source_stale
import dev.yoann.githubtrend.resources.updated_days
import dev.yoann.githubtrend.resources.updated_hours
import dev.yoann.githubtrend.resources.updated_months
import dev.yoann.githubtrend.resources.updated_weeks
import dev.yoann.githubtrend.resources.updated_years
import dev.yoann.githubtrend.resources.updated_yesterday
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

private val CardShape = RoundedCornerShape(14.dp)

@Composable
fun TrendingScreen(store: TrendingStore, account: AccountStore, startAt: StartScreen = StartScreen.Feed) {
    val state = store.state
    var showSettings by remember { mutableStateOf(startAt != StartScreen.Feed) }
    var showHidden by remember { mutableStateOf(false) }
    var listRepo by remember { mutableStateOf<TrendingRepo?>(null) }
    val accountState = account.state

    LaunchedEffect(accountState.signedIn, state.repos) {
        account.seedActions(state.repos)
    }
    // The anonymous REST path enriches a few rows per call; each answer
    // re-runs this effect so the rest of the feed follows.
    LaunchedEffect(state.repos, state.facts.size) {
        store.loadFacts(state.repos)
    }
    DeviceCodeDialog(accountState, onCancel = account::cancelSignIn)
    if (showHidden) {
        HiddenReposDialog(
            hidden = state.dismissed,
            onRestore = store::restoreOne,
            onRestoreAll = {
                store.restoreHidden()
                showHidden = false
            },
            onClose = { showHidden = false },
        )
    }

    // Settings is a page, not an overlay: it takes the window while it is open.
    if (showSettings) {
        SettingsPage(
            prefs = state.prefs,
            stats = state.stats,
            info = store.info,
            appVersion = store.appVersion,
            onChange = { next -> store.updatePrefs { next } },
            onClearCache = store::clearCache,
            logTail = store::logTail,
            onClearLogs = store::clearLogs,
            onExportPreferences = store::exportPreferences,
            onImportPreferences = store::importPreferences,
            onBack = { showSettings = false },
            startAt = startAt,
        )
        return
    }

    val sheetRepo = state.sheet?.let { slug -> state.repos.firstOrNull { it.fullName == slug } }
    // A refresh or a period change can drop the open repository from the feed;
    // close the sheet instead of leaving a slug that Escape still consumes.
    LaunchedEffect(state.sheet, state.repos) {
        val slug = state.sheet ?: return@LaunchedEffect
        if (state.repos.none { it.fullName == slug }) store.closeSheet()
    }
    if (sheetRepo != null) {
        RepoSheet(
            repo = sheetRepo,
            facts = state.facts[sheetRepo.fullName],
            colors = state.colors,
            signedIn = accountState.signedIn,
            starred = accountState.isStarred(sheetRepo.fullName),
            watched = accountState.isWatched(sheetRepo.fullName),
            pending = accountState.isPending(sheetRepo.fullName),
            showBanner = state.prefs.showBanners,
            showTopics = state.prefs.showTopics,
            contributors = state.contributorTotals[sheetRepo.fullName],
            onToggleStar = { account.toggleStar(sheetRepo, state.prefs.confirmUnstar) },
            onToggleWatch = { account.toggleWatch(sheetRepo, state.prefs.confirmUnwatch) },
            onOpenLists = { listRepo = sheetRepo },
            onHide = {
                store.dismiss(sheetRepo)
                store.closeSheet()
            },
            onClose = store::closeSheet,
        )
    }

    account.confirmation?.let { pending ->
        ConfirmActionDialog(
            repoName = pending.repo.fullName,
            star = pending.star,
            onConfirm = account::confirmPending,
            onDismiss = account::dismissConfirmation,
        )
    }

    listRepo?.let { repo ->
        StarListsDialog(
            repo = repo,
            starred = accountState.isStarred(repo.fullName),
            loadLists = account::starLists,
            loadMembership = { account.listMembership(repo) },
            createList = account::createStarList,
            save = { ids -> account.saveLists(repo, ids) },
            onClose = { listRepo = null },
        )
    }

    val searchFocus = remember { FocusRequester() }
    val rootFocus = remember { FocusRequester() }

    LaunchedEffect(Unit) { runCatching { rootFocus.requestFocus() } }

    BoxWithConstraints(
        Modifier.fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .focusRequester(rootFocus)
            .focusable()
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when {
                    event.isCtrlPressed && event.key == Key.F -> {
                        searchFocus.requestFocus()
                        true
                    }

                    event.isCtrlPressed && event.key == Key.R -> {
                        store.refresh(force = true)
                        true
                    }

                    event.key == Key.Escape -> when {
                        state.sheet != null -> {
                            store.closeSheet()
                            true
                        }

                        showHidden -> {
                            showHidden = false
                            true
                        }

                        state.query.isNotEmpty() -> {
                            store.setQuery("")
                            true
                        }

                        else -> false
                    }

                    else -> false
                }
            }
    ) {
        val wide = maxWidth >= 900.dp
        if (wide) {
            Row(Modifier.fillMaxSize()) {
                FilterRail(
                    state = state,
                    modifier = Modifier.width(300.dp).fillMaxHeight(),
                    searchFocus = searchFocus,
                    onQueryChange = store::setQuery,
                    onRangeChange = store::selectRange,
                    onToggleLanguage = store::toggleLanguage,
                    onClearLanguages = store::clearLanguages,
                )
                Box(Modifier.width(1.dp).fillMaxHeight().background(MaterialTheme.colorScheme.outlineVariant))
                TrendingContent(
                    state = state,
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    searchFocus = searchFocus,
                    onRefresh = { store.refresh(force = true) },
                    onQueryChange = store::setQuery,
                    onRangeChange = store::selectRange,
                    onToggleLanguage = store::toggleLanguage,
                    onClearLanguages = store::clearLanguages,
                    onShowLanguage = store::showLanguage,
                    account = account,
                    onDismiss = store::dismiss,
                    onOpenHidden = { showHidden = true },
                    onOpenSettings = { store.refreshStats(); showSettings = true },
                    onOpenSheet = store::openSheet,
                    compact = false,
                )
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                TrendingContent(
                    state = state,
                    modifier = Modifier.fillMaxSize(),
                    searchFocus = searchFocus,
                    onRefresh = { store.refresh(force = true) },
                    onQueryChange = store::setQuery,
                    onRangeChange = store::selectRange,
                    onToggleLanguage = store::toggleLanguage,
                    onClearLanguages = store::clearLanguages,
                    onShowLanguage = store::showLanguage,
                    account = account,
                    onDismiss = store::dismiss,
                    onOpenHidden = { showHidden = true },
                    onOpenSettings = { store.refreshStats(); showSettings = true },
                    onOpenSheet = store::openSheet,
                    compact = true,
                )
            }
        }
    }
}

@Composable
private fun FilterRail(
    state: TrendingUiState,
    modifier: Modifier,
    searchFocus: FocusRequester,
    onQueryChange: (String) -> Unit,
    onRangeChange: (TimeRange) -> Unit,
    onToggleLanguage: (String) -> Unit,
    onClearLanguages: () -> Unit,
) {
    Column(
        modifier.background(MaterialTheme.colorScheme.surface).padding(horizontal = 16.dp, vertical = 18.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Image(
                painter = painterResource(Res.drawable.logo),
                contentDescription = null,
                modifier = Modifier.size(26.dp).clip(RoundedCornerShape(7.dp)),
            )
            Spacer(Modifier.width(10.dp))
            Text(
                "GitHub Trend",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
        }

        Spacer(Modifier.height(18.dp))
        SearchField(state.query, onQueryChange, searchFocus)
        Spacer(Modifier.height(20.dp))

        RailLabel(stringResource(Res.string.period))
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            TimeRange.entries.forEach { range ->
                RangeRow(range, state.since == range, onRangeChange)
            }
        }

        Spacer(Modifier.height(20.dp))
        RailLabel(stringResource(Res.string.languages))

        var languageQuery by remember { mutableStateOf("") }
        val needle = languageQuery.trim()
        // The core ranks the whole catalogue (worldwide popularity first), so the
        // rail lists every language in two columns to keep it short.
        val railLanguages = state.railLanguages.filter {
            needle.isEmpty() || it.language.contains(needle, ignoreCase = true)
        }
        LanguageFilterField(languageQuery) { languageQuery = it }
        Spacer(Modifier.height(6.dp))

        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            item {
                LanguageRow(
                    label = stringResource(Res.string.all_languages),
                    selected = state.selectedLanguages.isEmpty(),
                    count = state.repos.size,
                    accent = MaterialTheme.colorScheme.primary,
                    onClick = onClearLanguages,
                )
            }
            items(railLanguages.chunked(2), key = { pair -> pair.first().language }) { pair ->
                Row(Modifier.fillMaxWidth()) {
                    pair.forEach { stat ->
                        val inFeed = state.repos.count { it.language == stat.language }
                        LanguageCell(
                            label = stat.language,
                            selected = stat.language in state.selectedLanguages,
                            // The loaded feed is what is being filtered; behind
                            // it, the cached feed count is the local evidence.
                            count = if (inFeed > 0) inFeed else stat.feed.toInt(),
                            accent = parseHexColor(state.colors[stat.language])
                                ?: MaterialTheme.colorScheme.primary,
                            onClick = { onToggleLanguage(stat.language) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }

        SourceFooter(state)
    }
}

@Composable
private fun RailLabel(text: String) {
    Text(
        text.uppercase(),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(start = 8.dp, bottom = 6.dp),
    )
}

@Composable
private fun RangeRow(range: TimeRange, selected: Boolean, onSelect: (TimeRange) -> Unit) {
    val background = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.14f) else Color.Transparent
    val tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
    Row(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(background)
            .clickable { onSelect(range) }
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            rangeLabel(range),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = tint,
        )
    }
}

@Composable
private fun LanguageCell(
    label: String,
    selected: Boolean,
    count: Int,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val background = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f) else Color.Transparent
    Row(
        modifier.clip(RoundedCornerShape(8.dp))
            .background(background)
            .clickable(onClick = onClick)
            .padding(start = 8.dp, end = 6.dp, top = 7.dp, bottom = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(accent))
        Spacer(Modifier.width(6.dp))
        Text(
            label,
            modifier = Modifier.weight(1f, fill = false),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (count > 0) {
            Spacer(Modifier.width(4.dp))
            Text(
                count.toString(),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun LanguageRow(
    label: String,
    selected: Boolean,
    count: Int,
    accent: Color,
    onClick: () -> Unit,
) {
    val background = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f) else Color.Transparent
    Row(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(background)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(accent))
        Spacer(Modifier.width(10.dp))
        Text(
            label,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (count > 0) {
            Text(
                count.toString(),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SourceFooter(state: TrendingUiState) {
    Column(Modifier.padding(top = 12.dp)) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(MaterialTheme.colorScheme.outlineVariant))
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            SourceBadge(state.source)
            Spacer(Modifier.weight(1f))
            Text(
                pluralStringResource(Res.plurals.repo_count, state.repos.size, state.repos.size),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SourceBadge(source: DataSource?) {
    if (source == null) return
    val (label, color) = when (source) {
        DataSource.NETWORK -> stringResource(Res.string.source_network) to MaterialTheme.colorScheme.secondary
        DataSource.CACHE -> stringResource(Res.string.source_cache) to MaterialTheme.colorScheme.onSurfaceVariant
        DataSource.STALE_CACHE -> stringResource(Res.string.source_stale) to MaterialTheme.colorScheme.error
    }
    Row(
        Modifier.clip(RoundedCornerShape(50))
            .background(color.copy(alpha = 0.12f))
            .padding(horizontal = 8.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(6.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, color = color)
    }
}

@Composable
private fun TrendingContent(
    state: TrendingUiState,
    modifier: Modifier,
    searchFocus: FocusRequester,
    onRefresh: () -> Unit,
    onQueryChange: (String) -> Unit,
    onRangeChange: (TimeRange) -> Unit,
    onToggleLanguage: (String) -> Unit,
    onClearLanguages: () -> Unit,
    onShowLanguage: (String) -> Unit,
    account: AccountStore,
    onDismiss: (TrendingRepo) -> Unit,
    onOpenHidden: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenSheet: (TrendingRepo) -> Unit,
    compact: Boolean,
) {
    val visible = state.visibleRepos
    val accountState = account.state

    Box(modifier, contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier.widthIn(max = 1120.dp).fillMaxWidth().fillMaxHeight()
                .padding(horizontal = if (compact) 14.dp else 24.dp)
        ) {
            Row(
                Modifier.fillMaxWidth().padding(top = if (compact) 18.dp else 22.dp, bottom = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "Trending",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            pluralStringResource(Res.plurals.repo_count, visible.size, visible.size),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (state.hiddenCount > 0) {
                            Text("  ·  ", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
                            TextButton(
                                onClick = onOpenHidden,
                                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
                            ) {
                                Text(
                                    pluralStringResource(Res.plurals.hidden_count, state.hiddenCount, state.hiddenCount),
                                    style = MaterialTheme.typography.labelSmall,
                                )
                            }
                        }
                    }
                }
                accountState.error?.let { message ->
                    Text(
                        message,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 260.dp).padding(end = 10.dp),
                    )
                }
                SourceBadge(state.source)
                Spacer(Modifier.width(10.dp))
                AccountChip(
                    state = accountState,
                    onSignIn = account::signIn,
                    onSignOut = account::signOut,
                )
                Spacer(Modifier.width(8.dp))
                RefreshButton(busy = state.isLoading, onClick = onRefresh)
                Spacer(Modifier.width(4.dp))
                ActionToggle(active = false, enabled = true, onClick = onOpenSettings) { tint, modifier ->
                    GlyphGear(tint, modifier)
                }
            }

            if (compact) {
                SearchField(state.query, onQueryChange, searchFocus)
                Spacer(Modifier.height(10.dp))
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TimeRange.entries.forEach { range ->
                        FilterChip(
                            selected = state.since == range,
                            onClick = { onRangeChange(range) },
                            label = { Text(rangeLabel(range)) },
                            colors = FilterChipDefaults.filterChipColors(),
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
                if (state.languages.isNotEmpty()) {
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilterChip(
                            selected = state.selectedLanguages.isEmpty(),
                            onClick = onClearLanguages,
                            label = { Text(stringResource(Res.string.all_languages)) },
                        )
                        state.quickLanguages.forEach { language ->
                            FilterChip(
                                selected = language in state.selectedLanguages,
                                onClick = { onToggleLanguage(language) },
                                label = { Text(language) },
                                leadingIcon = {
                                    Box(
                                        Modifier.size(7.dp).clip(CircleShape)
                                            .background(parseHexColor(state.colors[language]) ?: Color.Gray)
                                    )
                                },
                            )
                        }
                    }
                }
            }

            if (state.isLoading) {
                LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 2.dp))
            }

            if (state.quotaExhausted) {
                QuotaNotice(signedIn = accountState.signedIn, onSignIn = account::signIn)
            }

            Box(Modifier.weight(1f).fillMaxWidth()) {
                when {
                    state.error != null && state.repos.isEmpty() -> ErrorState(state.error, onRefresh)
                    visible.isEmpty() && state.isLoading -> LoadingState()
                    visible.isEmpty() && state.query.isNotBlank() -> NoResults(
                        namedLanguage(state.query, state.feedLanguages + state.catalog),
                        onShowLanguage,
                    )
                    visible.isEmpty() -> EmptyState(onRefresh)
                    else -> LazyColumn(
                        Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(top = 2.dp, bottom = 32.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        itemsIndexed(visible, key = { _, repo -> repo.fullName }) { index, repo ->
                            RepoCard(
                                repo = repo,
                                prefs = state.prefs,
                                languageColor = state.colors[repo.language],
                                rank = index + 1,
                                compact = compact,
                                account = account,
                                facts = state.facts[repo.fullName],
                                colors = state.colors,
                                onOpen = { onOpenSheet(repo) },
                                onDismiss = { onDismiss(repo) },
                            )
                        }
                }
            }
        }
        }
    }
}

/**
 * Signed out, GitHub allows sixty requests an hour and a full feed costs two
 * per row. When that runs out the rows keep their name and description but lose
 * licence, topics and counters, which looked like a rendering bug.
 */
@Composable
private fun QuotaNotice(signedIn: Boolean, onSignIn: () -> Unit) {
    Surface(
        Modifier.fillMaxWidth().padding(bottom = 8.dp),
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
    ) {
        Row(
            Modifier.padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GlyphInfo(MaterialTheme.colorScheme.onSurfaceVariant, Modifier.size(15.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                stringResource(Res.string.quota_exhausted),
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.weight(1f),
            )
            if (!signedIn) {
                TextButton(
                    onClick = onSignIn,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                ) {
                    Text(stringResource(Res.string.sign_in), style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}

@Composable
private fun LanguageFilterField(value: String, onValueChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = true,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
        shape = RoundedCornerShape(8.dp),
        placeholder = {
            Text(stringResource(Res.string.filter_languages), style = MaterialTheme.typography.bodySmall)
        },
        textStyle = MaterialTheme.typography.bodySmall,
    )
}

@Composable
private fun SearchField(
    value: String,
    onValueChange: (String) -> Unit,
    focus: FocusRequester,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = true,
        modifier = Modifier.fillMaxWidth().focusRequester(focus),
        shape = RoundedCornerShape(10.dp),
        placeholder = {
            Text(stringResource(Res.string.search_placeholder), style = MaterialTheme.typography.bodySmall)
        },
        leadingIcon = {
            SearchGlyph(MaterialTheme.colorScheme.onSurfaceVariant, Modifier.size(15.dp))
        },
        textStyle = MaterialTheme.typography.bodyMedium,
    )
}

@Composable
private fun Pill(label: String, content: Color, background: Color) {
    Surface(shape = RoundedCornerShape(6.dp), color = background, contentColor = content) {
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}

/** Coarse age of the feed. */
@Composable
private fun updatedLabel(secondsAgo: ULong): String? {
    val seconds = secondsAgo.toLong()
    return when {
        seconds < 3_600 -> null
        seconds < 86_400 -> stringResource(Res.string.updated_hours, seconds / 3_600)
        seconds < 172_800 -> stringResource(Res.string.updated_yesterday)
        seconds < 604_800 -> stringResource(Res.string.updated_days, seconds / 86_400)
        seconds < 2_419_200 -> stringResource(Res.string.updated_weeks, seconds / 604_800)
        seconds < 31_536_000 -> stringResource(Res.string.updated_months, seconds / 2_592_000)
        else -> stringResource(Res.string.updated_years, seconds / 31_536_000)
    }
}

@Composable
private fun ActionToggle(
    active: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    glyph: @Composable (Color, androidx.compose.ui.Modifier) -> Unit,
) {
    val tint = if (active) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }

    Box(
        Modifier.size(26.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        glyph(tint, Modifier.size(14.dp))
    }
}

@Composable
private fun RefreshButton(busy: Boolean, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.primary,
        contentColor = MaterialTheme.colorScheme.onPrimary,
        modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable(enabled = !busy, onClick = onClick),
    ) {
        Row(
            Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (busy) {
                CircularProgressIndicator(
                    modifier = Modifier.size(13.dp),
                    strokeWidth = 1.6.dp,
                    color = MaterialTheme.colorScheme.onPrimary,
                )
            } else {
                RefreshGlyph(MaterialTheme.colorScheme.onPrimary, Modifier.size(13.dp))
            }
            Spacer(Modifier.width(7.dp))
            Text(stringResource(Res.string.refresh), style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable
private fun RepoCard(
    repo: TrendingRepo,
    prefs: Preferences,
    languageColor: String?,
    rank: Int,
    compact: Boolean,
    account: AccountStore,
    facts: RepoFacts?,
    colors: Map<String, String>,
    onOpen: () -> Unit,
    onDismiss: () -> Unit,
) {
    val uriHandler = LocalUriHandler.current
    val scheme = MaterialTheme.colorScheme
    val accent = parseHexColor(languageColor) ?: scheme.primary
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val dense = prefs.density == "compact"

    Card(
        modifier = Modifier.fillMaxWidth()
            .clip(CardShape)
            .hoverable(interaction)
            .clickable(onClick = onOpen),
        shape = CardShape,
        colors = CardDefaults.cardColors(
            containerColor = if (hovered) scheme.surfaceContainerHigh else scheme.surface,
        ),
        border = BorderStroke(1.dp, scheme.outlineVariant),
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = if (dense) 9.dp else 12.dp)) {
            Text(
                rank.toString(),
                style = MaterialTheme.typography.labelMedium,
                color = scheme.onSurfaceVariant,
                modifier = Modifier.width(20.dp).padding(top = 3.dp),
            )

            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        buildAnnotatedString {
                            withStyle(SpanStyle(color = scheme.onSurfaceVariant)) {
                                append(repo.owner)
                                append(" / ")
                            }
                            withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) {
                                append(repo.repoName)
                            }
                        },
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (repo.starsGained > 0uL) {
                        Spacer(Modifier.width(10.dp))
                        Text(
                            "+${compactCount(repo.starsGained.toLong())}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.secondary,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }

                repo.description?.takeIf { it.isNotBlank() }?.let { description ->
                    Spacer(Modifier.height(5.dp))
                    Text(
                        description,
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant,
                        maxLines = if (dense) 1 else 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                if (prefs.showTopics && !dense && !facts?.topics.isNullOrEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        facts.topics.take(if (compact) 2 else 4).forEach { topic ->
                            Pill(topic, scheme.onSurfaceVariant, scheme.surfaceVariant)
                        }
                    }
                }

                if (prefs.showLanguageMix && !facts?.languages.isNullOrEmpty()) {
                    Spacer(Modifier.height(if (dense) 6.dp else 8.dp))
                    LanguageBar(facts.languages, colors, height = 5)
                }

                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    repo.language?.let { language ->
                        Box(Modifier.size(8.dp).clip(CircleShape).background(accent))
                        Spacer(Modifier.width(6.dp))
                        Text(language, style = MaterialTheme.typography.labelMedium)
                        Spacer(Modifier.width(16.dp))
                    }

                    facts?.license?.let { license ->
                        Pill(license, scheme.onSurfaceVariant, scheme.surfaceVariant)
                        Spacer(Modifier.width(12.dp))
                    }

                    facts?.let { label ->
                        if (label.openIssues > 0uL) {
                            Text(
                                "${compactCount(label.openIssues.toLong())} issues",
                                style = MaterialTheme.typography.labelSmall,
                                color = scheme.outline,
                            )
                            Spacer(Modifier.width(12.dp))
                        }
                        updatedLabel(label.pushedSecondsAgo)?.let { updated ->
                            Text(
                                updated,
                                style = MaterialTheme.typography.labelSmall,
                                color = scheme.outline,
                            )
                            Spacer(Modifier.width(12.dp))
                        }
                    }

                    StarGlyph(scheme.onSurfaceVariant, Modifier.size(14.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(
                        compactCount(repo.stars.toLong()),
                        style = MaterialTheme.typography.labelMedium,
                        color = scheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.width(14.dp))
                    ForkGlyph(scheme.onSurfaceVariant, Modifier.size(14.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(
                        compactCount(repo.forks.toLong()),
                        style = MaterialTheme.typography.labelMedium,
                        color = scheme.onSurfaceVariant,
                    )

                    Spacer(Modifier.weight(1f))

                    if (prefs.showAvatars && repo.builders.isNotEmpty()) {
                        Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            repo.builders.take(5).forEach { builder ->
                                AsyncImage(
                                    model = builder.avatarUrl,
                                    contentDescription = builder.login,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.size(22.dp).clip(CircleShape).border(
                                        1.dp,
                                        scheme.outlineVariant,
                                        CircleShape,
                                    ),
                                )
                            }
                            if (repo.builders.size > 5) {
                                Text(
                                    "+${repo.builders.size - 5}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = scheme.onSurfaceVariant,
                                    modifier = Modifier.align(Alignment.CenterVertically),
                                )
                            }
                        }
                        Spacer(Modifier.width(12.dp))
                    }

                    if (account.state.signedIn) {
                        ActionToggle(
                            active = account.state.isStarred(repo.fullName),
                            enabled = !account.state.isPending(repo.fullName),
                            onClick = { account.toggleStar(repo, prefs.confirmUnstar) },
                        ) { tint, modifier -> StarGlyph(tint, modifier) }
                        Spacer(Modifier.width(6.dp))
                        ActionToggle(
                            active = account.state.isWatched(repo.fullName),
                            enabled = !account.state.isPending(repo.fullName),
                            onClick = { account.toggleWatch(repo, prefs.confirmUnwatch) },
                        ) { tint, modifier -> EyeGlyph(tint, modifier) }
                        Spacer(Modifier.width(8.dp))
                    }

                    ActionToggle(
                        active = false,
                        enabled = true,
                        onClick = { onDismiss() },
                    ) { tint, modifier -> GlyphClose(tint, modifier) }
                    Spacer(Modifier.width(6.dp))

                    TextButton(
                        onClick = { uriHandler.openUri(repo.repositoryUrl) },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    ) {
                        OpenGlyph(scheme.primary, Modifier.size(13.dp))
                        Spacer(Modifier.width(5.dp))
                        Text(stringResource(Res.string.open), style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
    }
}

@Composable
private fun LoadingState() {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(26.dp))
    }
}

@Composable
private fun EmptyState(onRefresh: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            stringResource(Res.string.empty_title),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            stringResource(Res.string.empty_body),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(14.dp))
        TextButton(onClick = onRefresh) { Text(stringResource(Res.string.retry)) }
    }
}

@Composable
private fun NoResults(language: String?, onShowLanguage: (String) -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                stringResource(Res.string.no_results),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (language != null) {
                Spacer(Modifier.height(10.dp))
                TextButton(onClick = { onShowLanguage(language) }) {
                    Text(stringResource(Res.string.show_language_feed, language))
                }
            }
        }
    }
}

@Composable
private fun ErrorState(message: String, onRefresh: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            stringResource(Res.string.error_title),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.error,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            message,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 4,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(14.dp))
        TextButton(onClick = onRefresh) { Text(stringResource(Res.string.retry)) }
    }
}

@Composable
private fun rangeLabel(range: TimeRange): String = when (range) {
    TimeRange.Daily -> stringResource(Res.string.range_today)
    TimeRange.Weekly -> stringResource(Res.string.range_week)
    TimeRange.Monthly -> stringResource(Res.string.range_month)
    TimeRange.AllTime -> stringResource(Res.string.range_all)
}

fun compactCount(value: Long): String {
    if (value < 1_000) return value.toString()
    val units = listOf(1_000_000_000L to "B", 1_000_000L to "M", 1_000L to "k")
    val (divisor, suffix) = units.first { value >= it.first }
    val scaled = value.toDouble() / divisor
    val rounded = (scaled * 10).toLong() / 10.0
    val text = if (rounded == rounded.toLong().toDouble()) rounded.toLong().toString() else rounded.toString()
    return text + suffix
}

fun parseHexColor(hex: String?): Color? {
    if (hex == null) return null
    val clean = hex.removePrefix("#")
    val value = clean.toLongOrNull(16) ?: return null
    return when (clean.length) {
        6 -> Color(0xFF000000L or value)
        8 -> Color(value)
        else -> null
    }
}

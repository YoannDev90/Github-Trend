package dev.yoann.githubtrend.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.yoann.githubtrend.core.LanguageShare
import dev.yoann.githubtrend.core.RepoFacts
import dev.yoann.githubtrend.core.TrendingRepo
import dev.yoann.githubtrend.resources.Res
import dev.yoann.githubtrend.resources.age_days
import dev.yoann.githubtrend.resources.age_hours
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import coil3.compose.AsyncImage
import dev.yoann.githubtrend.resources.age_months
import dev.yoann.githubtrend.resources.age_now
import dev.yoann.githubtrend.resources.age_weeks
import dev.yoann.githubtrend.resources.age_years
import dev.yoann.githubtrend.resources.archived_label
import dev.yoann.githubtrend.resources.bytes_kb
import dev.yoann.githubtrend.resources.bytes_mb
import dev.yoann.githubtrend.resources.close
import dev.yoann.githubtrend.resources.code_mix
import dev.yoann.githubtrend.resources.created_label
import dev.yoann.githubtrend.resources.details
import dev.yoann.githubtrend.resources.dismiss
import dev.yoann.githubtrend.resources.forks_label
import dev.yoann.githubtrend.resources.homepage
import dev.yoann.githubtrend.resources.issues_label
import dev.yoann.githubtrend.resources.no_release
import dev.yoann.githubtrend.resources.open
import dev.yoann.githubtrend.resources.pulls_label
import dev.yoann.githubtrend.resources.push_label
import dev.yoann.githubtrend.resources.release_label
import dev.yoann.githubtrend.resources.size_label
import dev.yoann.githubtrend.resources.star_lists
import dev.yoann.githubtrend.resources.stars_label
import dev.yoann.githubtrend.resources.contributors_label
import dev.yoann.githubtrend.resources.topics_label
import dev.yoann.githubtrend.resources.watchers_label
import org.jetbrains.compose.resources.stringResource

/** A stacked bar of the languages a repository is written in. */
@Composable
fun LanguageBar(
    shares: List<LanguageShare>,
    colors: Map<String, String>,
    height: Int = 8,
    modifier: Modifier = Modifier,
) {
    val visible = shares.filter { it.percent >= 0.5 }
    if (visible.isEmpty()) return

    Row(
        modifier.fillMaxWidth().height(height.dp).background(
            MaterialTheme.colorScheme.surfaceVariant,
            RoundedCornerShape(height.dp),
        )
    ) {
        visible.forEach { share ->
            Box(
                Modifier.weight(share.percent.toFloat().coerceAtLeast(0.1f)).height(height.dp)
                    .background(colorOf(share, colors))
            )
        }
    }
}

private fun colorOf(share: LanguageShare, colors: Map<String, String>): Color =
    parseHexColor(share.color)
        ?: parseHexColor(colors[share.name])
        ?: Color.Gray

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RepoSheet(
    repo: TrendingRepo,
    facts: RepoFacts?,
    colors: Map<String, String>,
    signedIn: Boolean,
    starred: Boolean,
    watched: Boolean,
    pending: Boolean,
    showBanner: Boolean,
    showTopics: Boolean,
    contributors: Long?,
    onToggleStar: () -> Unit,
    onToggleWatch: () -> Unit,
    onOpenLists: () -> Unit,
    onHide: () -> Unit,
    onClose: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
        // The detail is the widest view in the app: Material caps sheets at
        // 640 dp, which left a phone-sized strip on a desktop window.
        sheetMaxWidth = Dp.Infinity,
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val wide = maxWidth >= 840.dp
            val scroll = rememberScrollState()
            val actions: @Composable () -> Unit = {
                SheetActions(
                    repo = repo,
                    signedIn = signedIn,
                    starred = starred,
                    watched = watched,
                    pending = pending,
                    onToggleStar = onToggleStar,
                    onToggleWatch = onToggleWatch,
                    onOpenLists = onOpenLists,
                    onHide = onHide,
                    onClose = onClose,
                )
            }

            if (wide) {
                // A detail page, not a strip: the panes scroll, the actions stay
                // pinned to the bottom of the sheet.
                Column(Modifier.fillMaxWidth().fillMaxHeight()) {
                    Row(
                        Modifier.weight(1f).verticalScroll(scroll)
                            .padding(start = 28.dp, end = 28.dp, bottom = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(32.dp),
                    ) {
                        Column(Modifier.weight(1.15f)) {
                            if (showBanner) SheetBanner(repo)
                            SheetHeader(repo, facts, colors)
                            facts?.let {
                                SheetCodeMix(it, colors, columns = 2)
                                if (showTopics) SheetTopics(it)
                            }
                        }
                        Column(Modifier.weight(1f)) {
                            SheetFacts(facts, contributors)
                        }
                    }
                    Row(
                        Modifier.fillMaxWidth()
                            .padding(horizontal = 28.dp, vertical = 14.dp),
                    ) {
                        actions()
                    }
                }
            } else {
                Column(
                    Modifier.fillMaxWidth().verticalScroll(scroll)
                        .padding(horizontal = 22.dp)
                        .padding(bottom = 26.dp),
                ) {
                    if (showBanner) SheetBanner(repo)
                    SheetHeader(repo, facts, colors)
                    facts?.let {
                        SheetCodeMix(it, colors, columns = 1)
                        SheetFacts(it, contributors)
                        if (showTopics) SheetTopics(it)
                    } ?: SheetFacts(null, contributors)
                    Spacer(Modifier.height(22.dp))
                    actions()
                }
            }
        }
    }
}

/**
 * GitHub's OpenGraph card for the repository: the one image that shows what the
 * project looks like without leaving the app. It is drawn at the top of the
 * sheet, cropped to a wide strip, and simply absent when the image fails.
 */
@Composable
private fun SheetBanner(repo: TrendingRepo) {
    val url = repo.bannerUrl?.takeIf { it.isNotBlank() } ?: return
    Spacer(Modifier.height(18.dp))
    AsyncImage(
        model = url,
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = Modifier
            .fillMaxWidth()
            .height(160.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant),
    )
    Spacer(Modifier.height(14.dp))
}

@Composable
private fun SheetHeader(repo: TrendingRepo, facts: RepoFacts?, colors: Map<String, String>) {
    val scheme = MaterialTheme.colorScheme
    Text(repo.owner, style = MaterialTheme.typography.labelLarge, color = scheme.onSurfaceVariant)
    Text(
        repo.repoName,
        style = MaterialTheme.typography.headlineSmall,
        fontWeight = FontWeight.SemiBold,
        color = scheme.onSurface,
    )

    Row(
        Modifier.padding(top = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        repo.language?.let { language ->
            Box(Modifier.size(8.dp).background(colorOfLanguage(language, colors), CircleShape))
            Text(language, style = MaterialTheme.typography.labelMedium)
        }
        facts?.license?.let { license -> Punch(license, scheme) }
        if (facts?.isArchived == true) {
            Punch(stringResource(Res.string.archived_label), scheme, warning = true)
        }
    }

    repo.description?.takeIf { it.isNotBlank() }?.let { description ->
        Spacer(Modifier.height(12.dp))
        Text(
            description,
            style = MaterialTheme.typography.bodyMedium,
            color = scheme.onSurfaceVariant,
        )
    }

    facts?.homepage?.takeIf { it.isNotBlank() }?.let { homepage ->
        val uriHandler = LocalUriHandler.current
        Spacer(Modifier.height(8.dp))
        TextButton(
            onClick = { uriHandler.openUri(homepage) },
            contentPadding = PaddingValues(horizontal = 0.dp, vertical = 0.dp),
        ) {
            Text(stringResource(Res.string.homepage), style = MaterialTheme.typography.labelMedium)
        }
    }
}

/** The stacked bar plus its legend, laid out in `columns` columns. */
@Composable
private fun SheetCodeMix(facts: RepoFacts, colors: Map<String, String>, columns: Int) {
    if (facts.languages.isEmpty()) return
    val scheme = MaterialTheme.colorScheme
    Spacer(Modifier.height(20.dp))
    Text(
        stringResource(Res.string.code_mix),
        style = MaterialTheme.typography.labelLarge,
        color = scheme.onSurfaceVariant,
    )
    Spacer(Modifier.height(8.dp))
    LanguageBar(facts.languages, colors, height = 12)
    Spacer(Modifier.height(10.dp))
    facts.languages.chunked(columns).forEach { row ->
        // A gutter keeps the trailing byte count of one cell away from the dot
        // of the next one.
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            row.forEach { share ->
                LanguageLegendRow(share, colors, Modifier.weight(1f))
            }
            repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

@Composable
private fun SheetFacts(facts: RepoFacts?, contributors: Long?) {
    if (facts == null) {
        Spacer(Modifier.height(16.dp))
        Text(
            stringResource(Res.string.details),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.outline,
        )
        return
    }
    Spacer(Modifier.height(20.dp))
    facts.tiles(contributors).chunked(2).forEach { pair ->
        Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
            pair.forEach { (label, value) -> FactTile(label, value, Modifier.weight(1f)) }
            if (pair.size == 1) Spacer(Modifier.weight(1f))
        }
    }
}

@Composable
private fun SheetTopics(facts: RepoFacts) {
    if (facts.topics.isEmpty()) return
    val scheme = MaterialTheme.colorScheme
    Spacer(Modifier.height(18.dp))
    Text(
        stringResource(Res.string.topics_label),
        style = MaterialTheme.typography.labelLarge,
        color = scheme.onSurfaceVariant,
    )
    Spacer(Modifier.height(6.dp))
    Text(
        facts.topics.joinToString("  ·  "),
        style = MaterialTheme.typography.bodySmall,
        color = scheme.onSurface,
    )
}

@Composable
private fun SheetActions(
    repo: TrendingRepo,
    signedIn: Boolean,
    starred: Boolean,
    watched: Boolean,
    pending: Boolean,
    onToggleStar: () -> Unit,
    onToggleWatch: () -> Unit,
    onOpenLists: () -> Unit,
    onHide: () -> Unit,
    onClose: () -> Unit,
) {
    val uriHandler = LocalUriHandler.current
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SheetAction(
            label = stringResource(Res.string.open),
            primary = true,
            onClick = { uriHandler.openUri(repo.repositoryUrl) },
        )
        if (signedIn) {
            SheetAction(
                label = stringResource(Res.string.stars_label),
                active = starred,
                enabled = !pending,
                onClick = onToggleStar,
            )
            SheetAction(
                label = stringResource(Res.string.watchers_label),
                active = watched,
                enabled = !pending,
                onClick = onToggleWatch,
            )
            SheetAction(label = stringResource(Res.string.star_lists), onClick = onOpenLists)
        }
        SheetAction(label = stringResource(Res.string.dismiss), onClick = onHide)
        Spacer(Modifier.weight(1f))
        SheetAction(label = stringResource(Res.string.close), onClick = onClose)
    }
}

/** Label/value pairs shown as tiles; the order is the reading order. */
@Composable
private fun RepoFacts.tiles(contributors: Long?): List<Pair<String, String>> = buildList {
    add(stringResource(Res.string.stars_label) to compactCount(stars.toLong()))
    add(stringResource(Res.string.forks_label) to compactCount(forks.toLong()))
    add(stringResource(Res.string.watchers_label) to compactCount(watchers.toLong()))
    add(stringResource(Res.string.issues_label) to compactCount(openIssues.toLong()))
    // The signed-out REST path does not carry these two: an absent tile and a
    // dash are honest, a zero and "no release" are not.
    if (!restSource) {
        add(stringResource(Res.string.pulls_label) to compactLong(openPulls))
    }
    add(stringResource(Res.string.size_label) to bytesLabel(sizeKb))
    add(stringResource(Res.string.created_label) to ageText(createdSecondsAgo))
    add(stringResource(Res.string.push_label) to ageText(pushedSecondsAgo))
    add(
        stringResource(Res.string.release_label) to
            if (restSource) "—" else (latestRelease ?: stringResource(Res.string.no_release))
    )
    // Unknown until the REST answer arrives: better absent than wrong.
    if (contributors != null) {
        add(stringResource(Res.string.contributors_label) to compactCount(contributors))
    }
}

/** The core carries the pull count as an unsigned value. */
private fun compactLong(value: ULong): String = compactCount(value.toLong())

@Composable
private fun LanguageLegendRow(
    share: LanguageShare,
    colors: Map<String, String>,
    modifier: Modifier = Modifier,
) {
    Row(
        // Without fillMaxWidth the weighted name collapses to its intrinsic
        // width and the cell overflows its half of the two-column legend.
        modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(9.dp).background(colorOf(share, colors), CircleShape))
        Spacer(Modifier.width(8.dp))
        Text(
            share.name,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(
            percentLabel(share.percent),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.width(10.dp))
        Text(
            bytesLabel(share.bytes / 1024u),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.outline,
            textAlign = TextAlign.End,
            modifier = Modifier.width(58.dp),
        )
    }
}

@Composable
private fun FactTile(label: String, value: String, modifier: Modifier = Modifier) {
    Surface(
        modifier.padding(3.dp),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 9.dp)) {
            Text(
                label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                value,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

@Composable
private fun SheetAction(
    label: String,
    onClick: () -> Unit,
    primary: Boolean = false,
    active: Boolean = false,
    enabled: Boolean = true,
) {
    val scheme = MaterialTheme.colorScheme
    val background = when {
        primary -> scheme.primary
        active -> scheme.primary.copy(alpha = 0.14f)
        else -> scheme.surfaceVariant
    }
    val content = when {
        primary -> scheme.onPrimary
        active -> scheme.primary
        else -> scheme.onSurfaceVariant
    }

    Surface(
        shape = RoundedCornerShape(10.dp),
        color = background,
        contentColor = content,
        modifier = Modifier.clickable(enabled = enabled, onClick = onClick),
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
        )
    }
}

@Composable
private fun Punch(label: String, scheme: androidx.compose.material3.ColorScheme, warning: Boolean = false) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = if (warning) scheme.errorContainer else scheme.surfaceVariant,
        contentColor = if (warning) scheme.onErrorContainer else scheme.onSurfaceVariant,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}

private fun colorOfLanguage(language: String, colors: Map<String, String>): Color =
    parseHexColor(colors[language]) ?: Color.Gray

/** Coarse age, in the same spirit as the row's "updated …". */
@Composable
fun ageText(secondsAgo: ULong): String {
    val seconds = secondsAgo.toLong()
    return when {
        seconds < 3_600 -> stringResource(Res.string.age_now)
        seconds < 86_400 -> stringResource(Res.string.age_hours, seconds / 3_600)
        seconds < 604_800 -> stringResource(Res.string.age_days, seconds / 86_400)
        seconds < 2_419_200 -> stringResource(Res.string.age_weeks, seconds / 604_800)
        seconds < 31_536_000 -> stringResource(Res.string.age_months, seconds / 2_592_000)
        else -> stringResource(Res.string.age_years, seconds / 31_536_000)
    }
}

@Composable
fun bytesLabel(kilobytes: ULong): String = when {
    kilobytes >= 1_024u -> stringResource(
        Res.string.bytes_mb,
        oneDecimal(kilobytes.toDouble() / 1_024.0),
    )
    else -> stringResource(Res.string.bytes_kb, kilobytes.toString())
}

/** "90.8 %". Built here rather than in a format string: a literal `%%` in a
 * resource is not consistently collapsed across Compose targets. */
fun percentLabel(percent: Double): String = oneDecimal(percent) + " %"

/** 56.94 -> "56.9", 100.0 -> "100". */
fun oneDecimal(value: Double): String {
    val scaled = (value * 10).toLong()
    val whole = scaled / 10
    val decimal = scaled % 10
    return if (decimal == 0L) whole.toString() else "$whole.$decimal"
}

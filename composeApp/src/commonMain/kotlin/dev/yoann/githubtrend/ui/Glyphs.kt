package dev.yoann.githubtrend.ui

import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CallSplit
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * The icons this app uses, taken from the Material set so they match the
 * platform. Thin wrappers keep the call sites readable and the sizes local.
 */
@Composable
fun SearchGlyph(tint: Color, modifier: Modifier = Modifier.size(16.dp)) {
    Icon(Icons.Rounded.Search, contentDescription = null, tint = tint, modifier = modifier)
}

@Composable
fun RefreshGlyph(tint: Color, modifier: Modifier = Modifier.size(16.dp)) {
    Icon(Icons.Rounded.Refresh, contentDescription = null, tint = tint, modifier = modifier)
}

@Composable
fun StarGlyph(tint: Color, modifier: Modifier = Modifier.size(14.dp)) {
    Icon(Icons.Rounded.Star, contentDescription = null, tint = tint, modifier = modifier)
}

/** Material has no fork glyph; the git split reads closest. */
@Composable
fun ForkGlyph(tint: Color, modifier: Modifier = Modifier.size(14.dp)) {
    Icon(Icons.Rounded.CallSplit, contentDescription = null, tint = tint, modifier = modifier)
}

@Composable
fun OpenGlyph(tint: Color, modifier: Modifier = Modifier.size(14.dp)) {
    Icon(Icons.Rounded.OpenInNew, contentDescription = null, tint = tint, modifier = modifier)
}

@Composable
fun EyeGlyph(tint: Color, modifier: Modifier = Modifier.size(16.dp)) {
    Icon(Icons.Rounded.Visibility, contentDescription = null, tint = tint, modifier = modifier)
}

@Composable
fun GlyphUser(tint: Color, modifier: Modifier = Modifier.size(16.dp)) {
    Icon(Icons.Rounded.Person, contentDescription = null, tint = tint, modifier = modifier)
}

@Composable
fun GlyphClose(tint: Color, modifier: Modifier = Modifier.size(16.dp)) {
    Icon(Icons.Rounded.Close, contentDescription = null, tint = tint, modifier = modifier)
}

@Composable
fun GlyphInfo(tint: Color, modifier: Modifier = Modifier.size(16.dp)) {
    Icon(Icons.Rounded.Info, contentDescription = null, tint = tint, modifier = modifier)
}

@Composable
fun GlyphGear(tint: Color, modifier: Modifier = Modifier.size(16.dp)) {
    Icon(Icons.Rounded.Settings, contentDescription = null, tint = tint, modifier = modifier)
}

@Composable
fun GlyphBack(tint: Color, modifier: Modifier = Modifier.size(16.dp)) {
    Icon(
        Icons.AutoMirrored.Rounded.ArrowBack,
        contentDescription = null,
        tint = tint,
        modifier = modifier,
    )
}

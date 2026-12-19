package dev.yoann.githubtrend.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import dev.yoann.githubtrend.resources.Res
import dev.yoann.githubtrend.resources.close
import dev.yoann.githubtrend.resources.hidden_empty
import dev.yoann.githubtrend.resources.hidden_hint
import dev.yoann.githubtrend.resources.hidden_title
import dev.yoann.githubtrend.resources.restore
import dev.yoann.githubtrend.resources.restore_all
import org.jetbrains.compose.resources.stringResource

/**
 * The repositories the user hid, one row each.
 *
 * Restoring one puts it back in the feed straight away; restoring the last one
 * leaves the dialog on its empty state until the reader closes it.
 */
@Composable
fun HiddenReposDialog(
    hidden: List<String>,
    onRestore: (String) -> Unit,
    onRestoreAll: () -> Unit,
    onClose: () -> Unit,
) {
    Dialog(onDismissRequest = onClose) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 3.dp,
        ) {
            Column(Modifier.widthIn(min = 320.dp, max = 520.dp).padding(20.dp)) {
                Text(
                    stringResource(Res.string.hidden_title),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    stringResource(Res.string.hidden_hint),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(12.dp))

                if (hidden.isEmpty()) {
                    Text(
                        stringResource(Res.string.hidden_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    LazyColumn(Modifier.heightIn(max = 360.dp)) {
                        items(hidden, key = { it }) { slug ->
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    slug,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontFamily = FontFamily.Monospace,
                                    maxLines = 1,
                                    modifier = Modifier.weight(1f),
                                )
                                TextButton(onClick = { onRestore(slug) }) {
                                    Text(
                                        stringResource(Res.string.restore),
                                        style = MaterialTheme.typography.labelSmall,
                                    )
                                }
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        }
                    }
                }

                Spacer(Modifier.height(8.dp))
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = onRestoreAll, enabled = hidden.isNotEmpty()) {
                        Text(
                            stringResource(Res.string.restore_all),
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                    TextButton(onClick = onClose) {
                        Text(
                            stringResource(Res.string.close),
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                }
            }
        }
    }
}

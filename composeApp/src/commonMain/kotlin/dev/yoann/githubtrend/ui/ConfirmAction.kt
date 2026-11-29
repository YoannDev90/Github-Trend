package dev.yoann.githubtrend.ui

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import dev.yoann.githubtrend.resources.Res
import dev.yoann.githubtrend.resources.cancel
import dev.yoann.githubtrend.resources.confirm_unstar_body
import dev.yoann.githubtrend.resources.confirm_unstar_title
import dev.yoann.githubtrend.resources.confirm_unwatch_body
import dev.yoann.githubtrend.resources.confirm_unwatch_title
import dev.yoann.githubtrend.resources.unstar
import dev.yoann.githubtrend.resources.unwatch
import org.jetbrains.compose.resources.stringResource

/**
 * The question asked before a star or a watch goes away.
 *
 * Adding is never asked about: only the destructive direction is.
 */
@Composable
fun ConfirmActionDialog(
    repoName: String,
    star: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                stringResource(
                    if (star) Res.string.confirm_unstar_title else Res.string.confirm_unwatch_title
                )
            )
        },
        text = {
            Text(
                stringResource(
                    if (star) Res.string.confirm_unstar_body else Res.string.confirm_unwatch_body,
                    repoName,
                ),
                style = MaterialTheme.typography.bodyMedium,
            )
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(stringResource(if (star) Res.string.unstar else Res.string.unwatch))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(Res.string.cancel))
            }
        },
    )
}

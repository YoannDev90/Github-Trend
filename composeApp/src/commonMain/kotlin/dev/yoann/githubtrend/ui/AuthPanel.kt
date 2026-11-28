package dev.yoann.githubtrend.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import dev.yoann.githubtrend.resources.Res
import dev.yoann.githubtrend.resources.cancel
import dev.yoann.githubtrend.resources.copy_code
import dev.yoann.githubtrend.resources.device_code_body
import dev.yoann.githubtrend.resources.device_code_title
import dev.yoann.githubtrend.resources.open_browser
import dev.yoann.githubtrend.resources.sign_in
import dev.yoann.githubtrend.resources.sign_out
import dev.yoann.githubtrend.resources.signed_in_as
import dev.yoann.githubtrend.resources.waiting_approval
import org.jetbrains.compose.resources.stringResource

/** The account corner of the header: a sign-in button, or who is connected. */
@Composable
fun AccountChip(
    state: AccountUiState,
    onSignIn: () -> Unit,
    onSignOut: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val session = state.session

    if (session == null) {
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = modifier
                .clip(RoundedCornerShape(10.dp))
                .clickable(enabled = !state.busy, onClick = onSignIn),
        ) {
            Row(
                Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (state.busy) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(13.dp),
                        strokeWidth = 1.6.dp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    GlyphUser(MaterialTheme.colorScheme.onSurfaceVariant, Modifier.size(14.dp))
                }
                Spacer(Modifier.width(7.dp))
                Text(stringResource(Res.string.sign_in), style = MaterialTheme.typography.labelMedium)
            }
        }
        return
    }

    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        session.avatarUrl?.let { avatar ->
            AsyncImage(
                model = avatar,
                contentDescription = stringResource(Res.string.signed_in_as, session.login),
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(24.dp).clip(CircleShape)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape),
            )
            Spacer(Modifier.width(8.dp))
        }
        Text(
            session.login,
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.width(4.dp))
        TextButton(onClick = onSignOut) {
            Text(stringResource(Res.string.sign_out), style = MaterialTheme.typography.labelSmall)
        }
    }
}

/**
 * Shown while the device flow waits for the user to approve in a browser.
 * Dismissing it cancels the pending poll.
 */
@Composable
fun DeviceCodeDialog(state: AccountUiState, onCancel: () -> Unit) {
    if (!state.busy) return

    val code = state.deviceCode
    val clipboard = LocalClipboardManager.current
    val uriHandler = LocalUriHandler.current

    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource(Res.string.device_code_title)) },
        text = {
            Column {
                Text(
                    stringResource(Res.string.device_code_body),
                    style = MaterialTheme.typography.bodySmall,
                )
                Spacer(Modifier.height(14.dp))

                if (code != null) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        modifier = Modifier.padding(end = 4.dp),
                    ) {
                        Text(
                            code.userCode,
                            style = MaterialTheme.typography.headlineSmall,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(onClick = {
                            clipboard.setText(AnnotatedString(code.userCode))
                        }) {
                            Text(stringResource(Res.string.copy_code), style = MaterialTheme.typography.labelMedium)
                        }
                        TextButton(onClick = { uriHandler.openUri(code.verificationUri) }) {
                            Text(stringResource(Res.string.open_browser), style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }

                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(13.dp),
                        strokeWidth = 1.6.dp,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        stringResource(Res.string.waiting_approval),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onCancel) {
                Text(stringResource(Res.string.cancel))
            }
        },
    )
}

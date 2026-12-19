package dev.yoann.githubtrend.ui

import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import dev.yoann.githubtrend.core.StarList
import dev.yoann.githubtrend.core.TrendingRepo
import dev.yoann.githubtrend.resources.Res
import dev.yoann.githubtrend.resources.cancel
import dev.yoann.githubtrend.resources.create_list
import dev.yoann.githubtrend.resources.lists_empty
import dev.yoann.githubtrend.resources.lists_will_star
import dev.yoann.githubtrend.resources.new_list
import dev.yoann.githubtrend.resources.new_list_name
import dev.yoann.githubtrend.resources.new_list_private
import dev.yoann.githubtrend.resources.save
import dev.yoann.githubtrend.resources.star_lists
import dev.yoann.githubtrend.resources.star_lists_hint
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

/**
 * Picks the star lists that hold one repository.
 *
 * GitHub only files *starred* repositories into lists. Rather than block the
 * checkboxes, saving stars the repository first, which is what the old client
 * did; the hint says so.
 */
@Composable
fun StarListsDialog(
    repo: TrendingRepo,
    starred: Boolean,
    loadLists: suspend () -> List<StarList>,
    loadMembership: suspend () -> List<String>,
    createList: suspend (String, Boolean) -> StarList,
    save: suspend (List<String>) -> Unit,
    onClose: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var lists by remember { mutableStateOf<List<StarList>>(emptyList()) }
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    var loading by remember { mutableStateOf(true) }
    var listsLoaded by remember { mutableStateOf(false) }
    var membershipLoaded by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var newName by remember { mutableStateOf("") }
    var newPrivate by remember { mutableStateOf(false) }

    LaunchedEffect(repo.fullName) {
        loading = true
        listsLoaded = false
        membershipLoaded = false
        error = null
        var failure: Throwable? = null
        runCatching { loadLists() }
            .onSuccess {
                lists = it
                listsLoaded = true
            }
            .onFailure { failure = it }
        runCatching { loadMembership() }
            .onSuccess {
                selected = it.toSet()
                membershipLoaded = true
            }
            .onFailure { failure = failure ?: it }
        error = failure?.message
        loading = false
    }

    fun create() {
        val name = newName.trim()
        if (name.isEmpty() || busy || loading) return
        busy = true
        error = null
        scope.launch {
            runCatching { createList(name, newPrivate) }
                .onSuccess { created ->
                    lists = (lists + created).distinctBy { it.id }
                    selected = selected + created.id
                    newName = ""
                    newPrivate = false
                }
                .onFailure { error = it.message }
            busy = false
        }
    }

    fun commit() {
        // Saving a set built from a failed load would wipe the memberships.
        if (busy || !listsLoaded || !membershipLoaded) return
        busy = true
        error = null
        scope.launch {
            runCatching { save(selected.toList()) }
                .onSuccess { onClose() }
                .onFailure { error = it.message }
            busy = false
        }
    }

    Dialog(onDismissRequest = onClose) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 3.dp,
        ) {
            Column(Modifier.widthIn(min = 360.dp, max = 560.dp).padding(20.dp)) {
                Text(
                    stringResource(Res.string.star_lists),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    repo.fullName,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    if (starred) {
                        stringResource(Res.string.star_lists_hint)
                    } else {
                        stringResource(Res.string.lists_will_star)
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(12.dp))

                when {
                    loading -> Box(Modifier.fillMaxWidth().height(72.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    }

                    lists.isEmpty() -> Text(
                        stringResource(Res.string.lists_empty),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    else -> LazyColumn(Modifier.heightIn(max = 300.dp)) {
                        items(lists, key = { it.id }) { list ->
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clickable(enabled = !busy) {
                                        selected = if (list.id in selected) {
                                            selected - list.id
                                        } else {
                                            selected + list.id
                                        }
                                    }
                                    .padding(vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(
                                    checked = list.id in selected,
                                    enabled = !busy,
                                    onCheckedChange = { checked ->
                                        selected = if (checked) selected + list.id else selected - list.id
                                    },
                                )
                                Column(Modifier.weight(1f)) {
                                    Text(list.name, style = MaterialTheme.typography.bodyMedium)
                                    list.description?.takeIf { it.isNotBlank() }?.let { text ->
                                        Text(
                                            text,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                                Text(
                                    "${list.itemCount}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                if (list.isPrivate) {
                                    Spacer(Modifier.width(6.dp))
                                    Box(
                                        Modifier
                                            .background(
                                                MaterialTheme.colorScheme.surfaceVariant,
                                                RoundedCornerShape(4.dp),
                                            )
                                            .padding(horizontal = 5.dp, vertical = 1.dp)
                                    ) {
                                        Text(
                                            stringResource(Res.string.new_list_private),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(12.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Spacer(Modifier.height(12.dp))

                Text(
                    stringResource(Res.string.new_list),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = newName,
                        onValueChange = { newName = it.take(100) },
                        placeholder = { Text(stringResource(Res.string.new_list_name)) },
                        singleLine = true,
                        enabled = !busy,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            stringResource(Res.string.new_list_private),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Switch(
                            checked = newPrivate,
                            onCheckedChange = { newPrivate = it },
                            enabled = !busy,
                        )
                    }
                    Spacer(Modifier.width(6.dp))
                    TextButton(
                        onClick = ::create,
                        enabled = !busy && !loading && newName.isNotBlank(),
                    ) {
                        Text(
                            stringResource(Res.string.create_list),
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                }

                error?.let { message ->
                    Spacer(Modifier.height(8.dp))
                    Text(
                        message,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }

                Spacer(Modifier.height(10.dp))
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (busy) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(10.dp))
                    }
                    TextButton(onClick = onClose) {
                        Text(stringResource(Res.string.cancel), style = MaterialTheme.typography.labelMedium)
                    }
                    TextButton(
                        onClick = ::commit,
                        enabled = !busy && !loading && listsLoaded && membershipLoaded,
                    ) {
                        Text(
                            stringResource(Res.string.save),
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                }
            }
        }
    }
}

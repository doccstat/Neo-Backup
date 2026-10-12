/* SPDX-License-Identifier: AGPL-3.0-or-later */
package com.machiav3lli.backup.ui.pages

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.machiav3lli.backup.R
import com.machiav3lli.backup.manager.handler.ShellCommands
import com.machiav3lli.backup.manager.profiles.ProfileBatch
import com.machiav3lli.backup.manager.profiles.ProfileSnapshot
import com.machiav3lli.backup.utils.ProfileTarget
import com.machiav3lli.backup.viewmodels.ProfileAppsVM

/** One selector shared by the existing app pages, not an additional navigation destination. */
@Composable
fun AppProfileSelector(viewModel: ProfileAppsVM) {
    if (!viewModel.canDiscover) return
    val state by viewModel.state.collectAsState()
    val selectedUser = state.user
    var expanded by remember { mutableStateOf(false) }
    Box(modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
        OutlinedButton(enabled = !state.busy, onClick = { expanded = true }) {
            Text(when {
                state.allProfiles -> stringResource(R.string.profile_all)
                selectedUser == null || selectedUser.id == ShellCommands.currentProfile -> stringResource(R.string.profile_current)
                else -> "${selectedUser.name} · user ${selectedUser.id}"
            })
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(text = { Text(stringResource(R.string.profile_current)) }, onClick = {
                expanded = false; viewModel.selectScope(null)
            })
            DropdownMenuItem(text = { Text(stringResource(R.string.profile_all)) }, onClick = {
                expanded = false; viewModel.selectScope(null, allProfiles = true)
            })
            state.users.filter { it.id != ShellCommands.currentProfile }.forEach { user ->
                DropdownMenuItem(text = {
                    Text("${user.name} · user ${user.id} · serial ${user.serial}" + if (user.unlocked) "" else " · locked/stopped")
                }, onClick = { expanded = false; viewModel.selectScope(user) })
            }
        }
    }
}

/** Snapshot-mode content of Home/Backup/Restore. The legacy owner catalog stays untouched. */
@Composable
fun ProfileAppsPage(viewModel: ProfileAppsVM, backupBoolean: Boolean? = null) {
    val state by viewModel.state.collectAsState()
    val restoreOnly = backupBoolean == false
    val available = state.visibleApps
    val compatible = remember(state.apps, state.snapshots) {
        state.apps.associate { it.key to ProfileBatch.compatibleSnapshots(it, state.snapshots[it.key].orEmpty()) }
    }
    val apps = if (restoreOnly) available.filter { compatible[it.key].orEmpty().isNotEmpty() } else available
    var selected by remember(state.user, state.allProfiles, state.apps, state.query) { mutableStateOf(emptySet<String>()) }
    val selectedVisible = selected.intersect(apps.map { it.key }.toSet())
    var detail by remember(state.user, state.allProfiles, state.apps) { mutableStateOf<ProfileTarget?>(null) }
    var confirmation by remember { mutableStateOf<ProfileBatch?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    fun plan(restoring: Boolean, targets: List<ProfileTarget>, keys: Set<String>, snapshots: Map<String, List<ProfileSnapshot>> = state.snapshots) {
        try { confirmation = ProfileBatch.plan(targets, keys, restoring, snapshots) }
        catch (e: IllegalArgumentException) { error = e.message }
    }
    fun toggle(app: ProfileTarget) { selected = if (app.key in selected) selected - app.key else selected + app.key }

    Scaffold(
        containerColor = Color.Transparent,
        topBar = {
            Column(modifier = Modifier.padding(12.dp)) {
                Text(stringResource(R.string.profile_data_notice), style = MaterialTheme.typography.bodySmall)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(enabled = !state.busy && apps.isNotEmpty(), onClick = {
                        selected = if (selectedVisible.size == apps.size) emptySet() else apps.map { it.key }.toSet()
                    }) { Text(stringResource(if (selectedVisible.size == apps.size && apps.isNotEmpty()) R.string.profile_clear_selection else R.string.profile_select_visible)) }
                    Text(stringResource(R.string.profile_selected_count, selectedVisible.size))
                }
                if (state.busy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                if (state.total > 0) Text(stringResource(R.string.profile_completed_count, state.completed, state.total))
                if (state.message.isNotEmpty()) Text(state.message, style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.fillMaxWidth().heightIn(max = 100.dp).verticalScroll(rememberScrollState()).padding(top = 4.dp))
            }
        },
        bottomBar = {
            Row(modifier = Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (backupBoolean != false) OutlinedButton(
                    enabled = !state.busy && selectedVisible.isNotEmpty(),
                    onClick = { plan(false, apps, selectedVisible) }, modifier = Modifier.weight(1f),
                ) { Text(stringResource(R.string.profile_backup_data)) }
                if (backupBoolean != true) OutlinedButton(
                    enabled = !state.busy && selectedVisible.isNotEmpty() && selectedVisible.all { compatible[it].orEmpty().isNotEmpty() },
                    onClick = { plan(true, apps, selectedVisible) }, modifier = Modifier.weight(1f),
                ) { Text(stringResource(R.string.profile_restore_latest)) }
            }
        },
    ) { padding ->
        LazyColumn(modifier = Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(8.dp)) {
            if (apps.isEmpty() && !state.busy) item { Text(stringResource(R.string.profile_no_apps)) }
            items(apps, key = { it.key }) { app ->
                ListItem(
                    modifier = Modifier.fillMaxWidth().combinedClickable(enabled = !state.busy,
                        onClick = { if (backupBoolean != null || selectedVisible.isNotEmpty()) toggle(app) else detail = app },
                        onLongClick = { toggle(app) }),
                    colors = ListItemDefaults.colors(containerColor = if (app.key in selectedVisible)
                        MaterialTheme.colorScheme.primaryContainer else Color.Transparent),
                    leadingContent = {
                        Checkbox(checked = app.key in selectedVisible, enabled = !state.busy,
                            modifier = Modifier.semantics { contentDescription = "${app.packageName}, user ${app.user.id}" },
                            onCheckedChange = { toggle(app) })
                    },
                    headlineContent = { Text(state.labels[app.key] ?: app.packageName) },
                    supportingContent = {
                        Column {
                            Text(app.packageName, style = MaterialTheme.typography.labelMedium)
                            Text("${app.user.name} · user ${app.user.id} · serial ${app.user.serial}")
                            Text(stringResource(R.string.profile_snapshot_count, compatible[app.key].orEmpty().size))
                        }
                    },
                    trailingContent = {
                        TextButton(enabled = !state.busy, onClick = { detail = app }) { Text(stringResource(R.string.profile_details)) }
                    },
                )
            }
        }
    }
    detail?.let { app ->
        AlertDialog(
            onDismissRequest = { detail = null },
            title = { Text(state.labels[app.key] ?: app.packageName) },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("${app.packageName}\nUser ${app.user.id}, serial ${app.user.serial}, UID ${app.uid}")
                    Text(stringResource(R.string.profile_snapshot_history))
                    compatible[app.key].orEmpty().forEach { snapshot ->
                        TextButton(enabled = !state.busy, onClick = {
                            detail = null
                            plan(true, listOf(app), setOf(app.key), mapOf(app.key to listOf(snapshot)))
                        }) { Text("${stringResource(R.string.restore)} ${snapshot.created}") }
                    }
                }
            },
            confirmButton = { TextButton(enabled = !state.busy, onClick = {
                detail = null; plan(false, listOf(app), setOf(app.key))
            }) { Text(stringResource(R.string.profile_backup_data)) } },
            dismissButton = { TextButton(onClick = { detail = null }) { Text(stringResource(R.string.dialogCancel)) } },
        )
    }
    confirmation?.let { batch ->
        AlertDialog(
            onDismissRequest = { confirmation = null },
            title = { Text(stringResource(if (batch.restoring) R.string.profile_confirm_restore else R.string.profile_confirm_backup)) },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(if (batch.restoring) R.string.profile_restore_warning else R.string.profile_backup_warning))
                    batch.items.forEach { item ->
                        Text("${item.target.packageName}\nUser ${item.target.user.id}, serial ${item.target.user.serial}, UID ${item.target.uid}" +
                            (item.snapshot?.let { "\nSnapshot ${it.created} (${it.id})" } ?: ""))
                    }
                }
            },
            confirmButton = { TextButton(enabled = !state.busy, onClick = {
                confirmation = null; selected = emptySet(); viewModel.run(batch)
            }) { Text(stringResource(if (batch.restoring) R.string.profile_replace_data else R.string.backup)) } },
            dismissButton = { TextButton(onClick = { confirmation = null }) { Text(stringResource(R.string.dialogCancel)) } },
        )
    }
    error?.let { message ->
        AlertDialog(onDismissRequest = { error = null }, title = { Text(stringResource(R.string.profile_selection_changed)) },
            text = { Text(message) }, confirmButton = { TextButton(onClick = { error = null }) { Text(stringResource(R.string.dialogCancel)) } })
    }
}

/* SPDX-License-Identifier: AGPL-3.0-or-later */
package com.machiav3lli.backup.ui.pages

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.TextButton
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.machiav3lli.backup.manager.profiles.ProfileBackupBackend
import com.machiav3lli.backup.utils.ProfileTarget
import com.machiav3lli.backup.utils.ProfileUser
import com.machiav3lli.backup.utils.extensions.koinNeoViewModel
import com.machiav3lli.backup.viewmodels.ProfilesVM

@Composable
fun ProfilesPage(viewModel: ProfilesVM = koinNeoViewModel()) {
    val state by viewModel.state.collectAsState()
    LaunchedEffect(Unit) { viewModel.refresh() }

    Scaffold(
        containerColor = androidx.compose.ui.graphics.Color.Transparent,
        topBar = {
            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Profiles", style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.weight(1f))
                    OutlinedButton(enabled = !state.busy, onClick = viewModel::refresh) {
                        Text("Refresh")
                    }
                }
                Text(
                    "Experimental: use disposable data first. Run one Neo in owner user 0. These manual snapshots are separate from Home, schedules and retention; APKs and permissions are never restored here.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    ) { padding ->
        if (state.busy && state.users.isEmpty()) {
            CircularProgressIndicator(modifier = Modifier.padding(padding).padding(24.dp))
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item {
                    Text("Android users", style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.padding(horizontal = 12.dp))
                }
                items(state.users, key = { "user-${it.id}-${it.serial}" }) { user ->
                    UserRow(user, state.user, state.busy) { viewModel.selectUser(user) }
                }
                item {
                    HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                    Text("Installed user apps", style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.padding(horizontal = 12.dp))
                }
                items(state.apps, key = { it.key }) { app ->
                    AppRow(app, state.app, state.busy) { viewModel.selectApp(app) }
                }
                state.app?.let { app ->
                    item { SnapshotSection(app, state.snapshots, state.busy, viewModel::backup, viewModel::restore) }
                }
                if (state.message.isNotEmpty()) item {
                    Card(modifier = Modifier.fillMaxWidth().padding(12.dp)) {
                        Text(state.message, modifier = Modifier.padding(12.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun UserRow(user: ProfileUser, selected: ProfileUser?, busy: Boolean, select: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
        Row(modifier = Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(modifier = Modifier.weight(1f)) {
                Text("${user.name} (user ${user.id})", style = MaterialTheme.typography.titleSmall)
                Text("serial ${user.serial} · ${if (user.unlocked) "unlocked" else "locked/stopped"}")
            }
            OutlinedButton(enabled = !busy && user.unlocked && selected?.id != user.id, onClick = select) {
                Text(if (selected?.id == user.id) "Selected" else "Select")
            }
        }
    }
}

@Composable
private fun AppRow(app: ProfileTarget, selected: ProfileTarget?, busy: Boolean, select: () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
        Row(modifier = Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(modifier = Modifier.weight(1f)) {
                Text(app.packageName, style = MaterialTheme.typography.titleSmall)
                Text("${app.versionName} (${app.versionCode}) · UID ${app.uid}")
            }
            OutlinedButton(enabled = !busy && selected?.key != app.key, onClick = select) {
                Text(if (selected?.key == app.key) "Selected" else "Open")
            }
        }
    }
}

@Composable
private fun SnapshotSection(
    app: ProfileTarget,
    snapshots: List<ProfileBackupBackend.Entry>,
    busy: Boolean,
    backup: (ProfileTarget) -> Unit,
    restore: (ProfileTarget, ProfileBackupBackend.Entry) -> Unit,
) {
    var confirmBackup by remember(app.key) { mutableStateOf(false) }
    var confirmRestore by remember(app.key) { mutableStateOf<ProfileBackupBackend.Entry?>(null) }
    if (confirmBackup || confirmRestore != null) {
        val entry = confirmRestore
        AlertDialog(
            onDismissRequest = { confirmBackup = false; confirmRestore = null },
            title = { Text(if (entry == null) "Back up profile data?" else "Replace profile data?") },
            text = {
                Text("${app.packageName}\nUser ${app.user.id}, serial ${app.user.serial}, UID ${app.uid}\n\n" +
                    if (entry == null) "Stop this app and back up existing CE, DE, external, OBB and media data. Cache and lib are excluded. The app remains stopped."
                    else "Snapshot ${entry.snapshot.created} → the SAME user/installation. This replaces current data in ${entry.snapshot.archives.joinToString { it.kind.name }}. There is no automatic rollback on interruption. The app remains stopped. APKs and permissions are unchanged.")
            },
            confirmButton = {
                TextButton(enabled = !busy, onClick = {
                    confirmBackup = false; confirmRestore = null
                    if (entry == null) backup(app) else restore(app, entry)
                }) { Text(if (entry == null) "Back up" else "Replace data") }
            },
            dismissButton = { TextButton(onClick = { confirmBackup = false; confirmRestore = null }) { Text("Cancel") } },
        )
    }
    Column(modifier = Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Data-only snapshots for ${app.packageName} / user ${app.user.id}", style = MaterialTheme.typography.titleMedium)
        Button(enabled = !busy, onClick = { confirmBackup = true }) { Text("Back up data") }
        if (snapshots.isEmpty()) Text("No profile snapshots yet.")
        snapshots.forEach { entry ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Row(modifier = Modifier.fillMaxWidth().padding(10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(entry.snapshot.created)
                        Text(entry.snapshot.archives.joinToString { it.kind.name.lowercase() })
                    }
                    OutlinedButton(enabled = !busy, onClick = { confirmRestore = entry }) { Text("Restore data") }
                }
            }
        }
    }
}

/* SPDX-License-Identifier: AGPL-3.0-or-later */
package com.machiav3lli.backup.viewmodels

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.machiav3lli.backup.NeoApp
import com.machiav3lli.backup.manager.handler.ShellCommands
import com.machiav3lli.backup.manager.profiles.ProfileBackupBackend
import com.machiav3lli.backup.manager.profiles.ProfileBatch
import com.machiav3lli.backup.manager.profiles.ProfileDiscovery
import com.machiav3lli.backup.manager.profiles.ProfileSnapshot
import com.machiav3lli.backup.utils.ProfileTarget
import com.machiav3lli.backup.utils.ProfileUser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Shared profile scope for Home, Backup and Restore, never a foreign entry in the legacy DB. */
class ProfileAppsVM : ViewModel() {
    data class State(
        val users: List<ProfileUser> = emptyList(),
        val user: ProfileUser? = null,
        val allProfiles: Boolean = false,
        val apps: List<ProfileTarget> = emptyList(),
        val labels: Map<String, String> = emptyMap(),
        val snapshots: Map<String, List<ProfileSnapshot>> = emptyMap(),
        val query: String = "",
        val busy: Boolean = false,
        val message: String = "",
        val completed: Int = 0,
        val total: Int = 0,
    ) {
        val usesSnapshots: Boolean get() = allProfiles || (user != null && user.id != ShellCommands.currentProfile)
        val visibleApps: List<ProfileTarget> get() = apps.filter { app ->
            listOf(app.packageName, labels[app.key].orEmpty(), app.user.name, app.user.id.toString())
                .any { it.contains(query.trim(), ignoreCase = true) }
        }
    }
    val canDiscover = ShellCommands.currentProfile == 0
    private val discovery = ProfileDiscovery(NeoApp.context)
    private val backend = ProfileBackupBackend(NeoApp.context)
    private val mutable = MutableStateFlow(State())
    val state = mutable.asStateFlow()

    private fun task(operation: suspend () -> Unit) {
        if (mutable.value.busy) return
        mutable.update { it.copy(busy = true, message = "", completed = 0, total = 0) }
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { operation() }
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) {
                mutable.update { it.copy(message = listOf(it.message, "Stopped: ${e.message ?: e.javaClass.simpleName}")
                    .filter { message -> message.isNotBlank() }.joinToString("\n")) }
            } finally { mutable.update { it.copy(busy = false) } }
        }
    }

    fun setSearchQuery(query: String) { mutable.update { it.copy(query = query) } }

    fun refresh() {
        if (canDiscover) task { load() }
    }

    fun selectScope(user: ProfileUser?, allProfiles: Boolean = false) {
        if (mutable.value.busy) return
        mutable.update { it.copy(user = user, allProfiles = allProfiles, apps = emptyList(), snapshots = emptyMap()) }
        task { load() }
    }

    private fun load() {
        // Clear stale catalogs even if discovery fails. Never fall back from a missing clone to owner.
        mutable.update { it.copy(apps = emptyList(), labels = emptyMap(), snapshots = emptyMap()) }
        val users = discovery.users()
        mutable.update { it.copy(users = users) }
        if (!mutable.value.usesSnapshots) return
        val expected = mutable.value.user
        val selected = if (mutable.value.allProfiles) users else listOf(
            users.singleOrNull { it.id == expected?.id && it.serial == expected.serial }
                ?: error("Selected profile no longer exists; choose a profile again")
        )
        val messages = mutableListOf<String>()
        val apps = selected.flatMap { user ->
            if (!user.unlocked) {
                messages += "User ${user.id} is locked/stopped; its apps are not listed."
                emptyList()
            } else try { discovery.apps(user) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                messages += "User ${user.id}: ${e.message}"
                emptyList()
            }
        }
        // Owner PackageManager is used ONLY for presentation; identities and data paths come from the root probe.
        val labels = apps.associate { app -> app.key to runCatching {
            val pm = NeoApp.context.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(app.packageName, 0)).toString()
        }.getOrDefault(app.packageName) }
        val snapshots = apps.associate { app -> app.key to if (NeoApp.backupRoot == null) emptyList() else try {
            backend.snapshots(app).map { it.snapshot }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            messages += "${app.packageName} / user ${app.user.id}: cannot list snapshots: ${e.message}"
            emptyList()
        } }
        if (NeoApp.backupRoot == null) messages += "Configure a backup folder in Settings before backing up."
        mutable.update { it.copy(apps = apps.sortedWith(compareBy({ it.user.id }, { labels[it.key] }, { it.packageName })),
            labels = labels, snapshots = snapshots, message = messages.joinToString("\n")) }
    }

    fun run(batch: ProfileBatch) = task {
        mutable.update { it.copy(total = batch.items.size) }
        NeoApp.wakelock(true)
        try {
            batch.execute(
                current = discovery::current,
                backup = { app ->
                    val entry = backend.backup(app)
                    mutable.update { it.copy(snapshots = it.snapshots +
                        (app.key to (listOf(entry.snapshot) + it.snapshots[app.key].orEmpty()))) }
                },
                restore = backend::restore,
                progress = { completed, item -> mutable.update { it.copy(completed = completed,
                    message = item?.let { "${it.target.packageName} / user ${it.target.user.id}" }.orEmpty()) } },
            )
            mutable.update { it.copy(message = "Completed. Apps remain stopped; open them manually. APKs and permissions were not changed.") }
        } finally { NeoApp.wakelock(false) }
    }
}

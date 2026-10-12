/*
 * Neo Backup: open-source apps backup and restore app.
 * Copyright (C) 2020  Antonios Hazim
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as
 * published by the Free Software Foundation, either version 3 of the
 * License, or (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU Affero General Public License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */
package com.machiav3lli.backup.viewmodels

import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.viewModelScope
import com.machiav3lli.backup.NeoApp
import com.machiav3lli.backup.R
import com.machiav3lli.backup.STATEFLOW_SUBSCRIBE_BUFFER
import com.machiav3lli.backup.data.dbs.entity.AppExtras
import com.machiav3lli.backup.data.dbs.entity.Backup
import com.machiav3lli.backup.data.dbs.entity.ExtrasTags
import com.machiav3lli.backup.data.entity.AppState
import com.machiav3lli.backup.data.entity.Package
import com.machiav3lli.backup.data.repository.AppExtrasRepository
import com.machiav3lli.backup.data.repository.BlocklistRepository
import com.machiav3lli.backup.data.repository.PackageRepository
import com.machiav3lli.backup.manager.handler.BackupRestoreHelper
import com.machiav3lli.backup.manager.handler.ShellCommands.Companion.currentProfile
import com.machiav3lli.backup.manager.handler.showNotification
import com.machiav3lli.backup.manager.profiles.ProfileBackupBackend
import com.machiav3lli.backup.manager.profiles.ProfileBatch
import com.machiav3lli.backup.manager.profiles.ProfileDiscovery
import com.machiav3lli.backup.manager.profiles.ProfileSnapshot
import com.machiav3lli.backup.utils.ProfileTarget
import com.machiav3lli.backup.ui.activities.NeoActivity
import com.machiav3lli.backup.utils.SystemUtils
import com.machiav3lli.backup.utils.TraceUtils.trace
import com.machiav3lli.backup.utils.extensions.NeoViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@OptIn(ExperimentalCoroutinesApi::class)
class AppVM(
    private val appExtrasRepository: AppExtrasRepository,
    private val packageRepository: PackageRepository,
    private val blocklistRepository: BlocklistRepository,
) : NeoViewModel() {
    private val packageName: MutableStateFlow<String> = MutableStateFlow("")

    private val appExtras = appExtrasRepository.getFlow(packageName).mapLatest {
        it ?: AppExtras(packageName.value ?: "")
    }

    private val allTags = appExtrasRepository.getTagsMapFlow()
        .mapLatest { it.map(ExtrasTags::customTags).flatten().toSet() }
        .trace { "*** allTags <<- ${it.size}" }

    val appState = combine(
        packageName,
        packageRepository.getPackagesFlow(),
        packageRepository.getBackupsListFlow(),
        appExtras,
        allTags,
    ) { name, pkgs, bkups, extras, tags ->
        AppState(
            pkg = pkgs.find { it.packageName == name },
            backups = bkups,
            appExtras = extras,
            allTags = tags,
        )
    }
        .stateIn(
            viewModelScope,
            started = SharingStarted.WhileSubscribed(STATEFLOW_SUBSCRIBE_BUFFER),
            AppState()
        )

    val snackbarText: StateFlow<String>
        field = MutableStateFlow("")

    private var notificationId: Int = SystemUtils.now.toInt()
    val dismissNow = mutableStateOf(false)

    data class Profiles(
        val targets: List<ProfileTarget> = emptyList(),
        val snapshots: List<ProfileSnapshot> = emptyList(),
        val message: String = "",
        val result: String = "",
        val busy: Boolean = false,
    )
    val profiles: StateFlow<Profiles>
        field = MutableStateFlow(Profiles())
    private var profileLoad: Job? = null

    fun setApp(pn: String) {
        packageName.value = pn
        profiles.update { Profiles(busy = it.busy) }
        refreshProfiles()
    }

    fun refreshProfiles() {
        profileLoad?.cancel()
        if (currentProfile != 0) return
        val pn = packageName.value
        profiles.update { it.copy(targets = emptyList(), snapshots = emptyList(),
            message = NeoApp.context.getString(R.string.profile_loading)) }
        profileLoad = viewModelScope.launch {
            try {
                val loaded = withContext(Dispatchers.IO) {
                    val discovery = ProfileDiscovery(NeoApp.context)
                    val backend = ProfileBackupBackend(NeoApp.context)
                    val messages = mutableListOf<String>()
                    val targets = discovery.users().flatMap { user ->
                        if (!user.unlocked) {
                            messages += "User ${user.id} is locked/stopped."
                            emptyList()
                        } else try { discovery.apps(user).filter { it.packageName == pn } }
                        catch (e: CancellationException) { throw e }
                        catch (e: Exception) { messages += "User ${user.id}: ${e.message}"; emptyList() }
                    }
                    val snapshots = targets.flatMap { target ->
                        if (NeoApp.backupRoot == null) emptyList() else try {
                            ProfileBatch.compatibleSnapshots(target, backend.snapshots(target).map { it.snapshot })
                        } catch (e: CancellationException) { throw e }
                        catch (e: Exception) { messages += "User ${target.user.id}: ${e.message}"; emptyList() }
                    }
                    Profiles(targets, snapshots, messages.joinToString("\n"))
                }
                profiles.update { it.copy(targets = loaded.targets, snapshots = loaded.snapshots, message = loaded.message) }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { profiles.update { it.copy(message = "Other profiles unavailable: ${e.message}") } }
        }
    }

    fun restoreProfile(snapshot: ProfileSnapshot) {
        if (profiles.value.busy || snapshot.target.packageName != packageName.value) return
        profiles.update { it.copy(busy = true, result = "") }
        viewModelScope.launch {
            NeoApp.wakelock(true)
            var message = "Restore interrupted; target data may be partial."
            try {
                withContext(Dispatchers.IO) { ProfileBackupBackend(NeoApp.context).restore(snapshot.target, snapshot) }
                message = NeoApp.context.getString(R.string.restoreSuccess)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { message = "Restore stopped: ${e.message}" }
            finally {
                NeoApp.wakelock(false)
                profiles.update { it.copy(busy = false,
                    result = if (packageName.value == snapshot.target.packageName) message else "") }
                refreshProfiles()
            }
        }
    }

    fun setSnackbarText(value: String) {
        viewModelScope.launch { snackbarText.update { value } }
    }

    fun updatePackage(packageName: String) {
        viewModelScope.launch {
            packageRepository.updatePackage(packageName)
        }
    }

    fun uninstallApp() {
        viewModelScope.launch {
            appState.value.pkg?.let { pkg ->
                val users = listOf(currentProfile.toString())
                packageRepository.uninstall(
                    mPackage = pkg,
                    users = users,
                    onDismiss = { dismissNow.value = true }
                ) { message ->
                    showNotification(
                        NeoApp.NB,
                        NeoActivity::class.java,
                        notificationId++,
                        pkg.packageLabel,
                        message,
                        true
                    )
                }
                updatePackage(pkg.packageName)
            }
        }
    }

    fun enableDisableApp(packageName: String, enable: Boolean) {
        viewModelScope.launch {
            val users = listOf(currentProfile.toString())
            packageRepository.enableDisable(packageName, users, enable)
            updatePackage(packageName)
        }
    }

    fun deleteBackup(backup: Backup) {              //TODO hg42 launchDeleteBackup ?
        viewModelScope.launch {
            packageRepository.deleteBackup(appState.value.pkg, backup) {
                dismissNow.value = true
            }
            updatePackage(backup.packageName)
        }
    }

    fun deleteAllBackups() {
        viewModelScope.launch {
            packageRepository.deleteAllBackups(appState.value.pkg) {
                dismissNow.value = true
            }
            updatePackage(packageName.value)
        }
    }

    fun setExtras(packageName: String, appExtras: AppExtras?) {
        viewModelScope.launch {
            appExtrasRepository.replaceExtras(packageName, appExtras)
            updatePackage(packageName)
        }
    }

    fun enforceBackupsLimit(pkg: Package) {
        viewModelScope.launch {
            BackupRestoreHelper.housekeepingPackageBackups(pkg)
            updatePackage(pkg.packageName)
        }
    }

    fun rewriteBackup(backup: Backup, changedBackup: Backup) {
        viewModelScope.launch {
            packageRepository.rewriteBackup(appState.value.pkg, backup, changedBackup)
        }
    }

    fun addToBlocklist(packageName: String) {
        viewModelScope.launch {
            blocklistRepository.addToGlobalBlocklist(packageName)
        }
    }
}
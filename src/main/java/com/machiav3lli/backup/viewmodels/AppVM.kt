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
import com.machiav3lli.backup.manager.profiles.LegacyProfileVault
import com.machiav3lli.backup.utils.ProfileRules
import com.machiav3lli.backup.manager.profiles.ProfileDiscovery
import com.machiav3lli.backup.manager.profiles.ProfileSnapshot
import com.machiav3lli.backup.utils.ProfileData
import com.machiav3lli.backup.utils.ProfileTarget
import com.machiav3lli.backup.ui.activities.NeoActivity
import com.machiav3lli.backup.utils.TraceUtils.trace
import com.machiav3lli.backup.utils.extensions.NeoViewModel
import com.machiav3lli.backup.utils.showNotification
import kotlinx.collections.immutable.minus
import kotlinx.collections.immutable.toPersistentSet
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
        it ?: AppExtras(packageName.value)
    }

    private val allTags = appExtrasRepository.getTagsMapFlow()
        .mapLatest { it.flatMap(ExtrasTags::customTags).toPersistentSet() }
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
            suggestionTags = tags.minus(extras.customTags),
        )
    }
        .stateIn(
            viewModelScope,
            started = SharingStarted.WhileSubscribed(STATEFLOW_SUBSCRIBE_BUFFER),
            AppState()
        )

    val snackbarText: StateFlow<String>
        field = MutableStateFlow("")

    val dismissNow = mutableStateOf(false)

    data class Profiles(
        val targets: List<ProfileTarget> = emptyList(),
        val snapshots: List<ProfileSnapshot> = emptyList(),
        val message: String = "",
        val historyMessage: String = "",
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
        profiles.update { it.copy(targets = emptyList(), snapshots = emptyList(), historyMessage = "",
            message = NeoApp.context.getString(R.string.profile_loading)) }
        profileLoad = viewModelScope.launch {
            launch {
                try {
                    val copies = withContext(Dispatchers.IO) { ProfileDiscovery(NeoApp.context).copies(pn) }
                    profiles.update { it.copy(targets = copies.targets, message = copies.messages.joinToString("\n")) }
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { profiles.update { it.copy(message = NeoApp.context.getString(R.string.profile_discovery_failed, e.localizedMessage)) } }
            }
            // History neither blocks target choices nor depends on the source user still existing.
            launch {
                try {
                    val snapshots = withContext(Dispatchers.IO) {
                        LegacyProfileVault.snapshots(pn).map { it.snapshot }
                    }
                    profiles.update { it.copy(snapshots = snapshots) }
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { profiles.update { it.copy(historyMessage = NeoApp.context.getString(R.string.profile_history_failed, e.localizedMessage)) } }
            }
        }
    }

    fun restoreVault(app: Package, target: ProfileTarget, snapshot: ProfileSnapshot, kinds: Set<ProfileData>) {
        if (profiles.value.busy || target.packageName != packageName.value) return
        profiles.update { it.copy(busy = true, result = "") }
        viewModelScope.launch {
            NeoApp.wakelock(true)
            var message = NeoApp.context.getString(R.string.restoreFailure)
            try {
                withContext(Dispatchers.IO) {
                    ProfileRules.requireRestore(snapshot.target, target)
                    LegacyProfileVault.withBackup(snapshot, kinds, NeoApp.context.cacheDir) { backup ->
                        val result = BackupRestoreHelper.restore(NeoApp.context, null, requireNotNull(NeoApp.shellHandler),
                            app, kinds.fold(0) { mask, kind -> mask or kind.mode }, backup, destination = target)
                        check(result.succeeded) { result.message }
                    }
                }
                message = NeoApp.context.getString(R.string.restoreSuccess)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { message = NeoApp.context.getString(R.string.profile_action_error, target.user.id, e.localizedMessage) }
            finally {
                NeoApp.wakelock(false)
                profiles.update { it.copy(busy = false,
                    result = if (packageName.value == target.packageName) message else "") }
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
                    NeoApp.NB.showNotification(
                        parentActivity = NeoActivity::class.java,
                        title = pkg.packageLabel,
                        text = message,
                        autoCancel = true,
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

    fun deleteBackup(backup: Backup) {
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

    fun rewriteBackup(backup: Backup, transform: Backup.() -> Backup) {
        viewModelScope.launch {
            packageRepository.rewriteBackup(appState.value.pkg, backup, transform)
        }
    }

    fun addToBlocklist(packageName: String) {
        viewModelScope.launch {
            blocklistRepository.addToGlobalBlocklist(packageName)
        }
    }
}
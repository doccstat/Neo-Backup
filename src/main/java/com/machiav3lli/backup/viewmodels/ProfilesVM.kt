/* SPDX-License-Identifier: AGPL-3.0-or-later */
package com.machiav3lli.backup.viewmodels

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.machiav3lli.backup.NeoApp
import com.machiav3lli.backup.manager.handler.ShellCommands
import com.machiav3lli.backup.manager.profiles.ProfileBackupBackend
import com.machiav3lli.backup.manager.profiles.ProfileDiscovery
import com.machiav3lli.backup.utils.ProfileTarget
import com.machiav3lli.backup.utils.ProfileUser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ProfilesVM : ViewModel() {
    data class State(
        val users: List<ProfileUser> = emptyList(),
        val user: ProfileUser? = null,
        val apps: List<ProfileTarget> = emptyList(),
        val app: ProfileTarget? = null,
        val snapshots: List<ProfileBackupBackend.Entry> = emptyList(),
        val busy: Boolean = false,
        val message: String = "",
    )
    private val discovery = ProfileDiscovery(NeoApp.context)
    private val backend = ProfileBackupBackend(NeoApp.context)
    private val mutable = MutableStateFlow(State())
    val state = mutable.asStateFlow()

    private fun task(operation: suspend () -> Unit) {
        if (mutable.value.busy) return
        mutable.update { it.copy(busy = true, message = "") }
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { operation() }
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) {
                mutable.update { it.copy(message = e.message ?: e.javaClass.simpleName) }
            } finally { mutable.update { it.copy(busy = false) } }
        }
    }

    fun refresh() = task {
        val users = discovery.users()
        val previous = mutable.value.user
        val user = users.find { it.id == previous?.id && it.serial == previous.serial }
            ?: users.find { it.id == ShellCommands.currentProfile }
        mutable.update { it.copy(users = users, user = user, apps = emptyList(), app = null, snapshots = emptyList()) }
        if (user?.unlocked == true) mutable.update { it.copy(apps = discovery.apps(user)) }
    }

    fun selectUser(user: ProfileUser) = task {
        mutable.update { it.copy(user = user, apps = emptyList(), app = null, snapshots = emptyList()) }
        val apps = discovery.apps(user)
        mutable.update { it.copy(apps = apps) }
    }

    fun selectApp(app: ProfileTarget) = task {
        mutable.update { it.copy(app = app, snapshots = emptyList()) }
        val snapshots = backend.snapshots(app)
        mutable.update { it.copy(snapshots = snapshots) }
    }

    fun backup(app: ProfileTarget) = task {
        NeoApp.wakelock(true)
        try {
            backend.backup(app)
            val snapshots = backend.snapshots(app)
            mutable.update { it.copy(snapshots = snapshots, message = "Backup completed for user ${app.user.id}. The app remains stopped; open it manually.") }
        } finally { NeoApp.wakelock(false) }
    }

    fun restore(app: ProfileTarget, entry: ProfileBackupBackend.Entry) = task {
        NeoApp.wakelock(true)
        try {
            backend.restore(app, entry)
            mutable.update { it.copy(message = "Data restored to user ${app.user.id}. Open the app manually. APK and permissions were not changed.") }
        } finally { NeoApp.wakelock(false) }
    }
}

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
package com.machiav3lli.backup.manager.tasks

import com.machiav3lli.backup.NeoApp
import com.machiav3lli.backup.MODE_UNSET
import com.machiav3lli.backup.data.entity.ActionResult
import com.machiav3lli.backup.data.entity.Package
import com.machiav3lli.backup.manager.handler.BackupRestoreHelper
import com.machiav3lli.backup.manager.handler.ShellHandler
import com.machiav3lli.backup.manager.profiles.ProfileDiscovery
import com.machiav3lli.backup.R
import com.machiav3lli.backup.utils.ProfileTarget
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import com.machiav3lli.backup.ui.activities.NeoActivity
import com.machiav3lli.backup.utils.SystemUtils
import kotlin.system.measureTimeMillis

class BackupActionTask(
    appInfo: Package, oAndBackupX: NeoActivity, shellHandler: ShellHandler, backupMode: Int,
    profileModes: Map<ProfileTarget, Int> = emptyMap(),
    currentCopy: ProfileTarget? = null,
    setInfoBar: (String) -> Unit,
) : BaseActionTask(
    appInfo, oAndBackupX, shellHandler, backupMode,
    BackupRestoreHelper.ActionType.BACKUP, setInfoBar,
) {
    private val sources = buildMap<ProfileTarget?, Int> {
        putAll(profileModes)
        if (mode != MODE_UNSET) put(currentCopy, mode)
    }

    override fun onPreExecute() {
        super.onPreExecute()
        notificationId = SystemUtils.now.toInt()
    }

    override suspend fun doInBackground(vararg params: Void?): ActionResult? {
        val mainActivityX = neoActivityReference.get()?.takeIf { !it.isFinishing }
            ?: return ActionResult(app, null, "", false)

        val time = measureTimeMillis {
            publishProgress()
            NeoApp.wakelock(true)
            try {
                require(sources.isNotEmpty())
                val discovery = ProfileDiscovery(mainActivityX)
                sources.keys.filterNotNull().forEach {
                    require(it.packageName == app.packageName)
                    discovery.current(it)
                }
                for ((source, selectedMode) in sources) {
                    currentCoroutineContext().ensureActive()
                    val saved = BackupRestoreHelper.backup(mainActivityX, null, shellHandler, app, selectedMode, source)
                    result = saved
                    check(saved.succeeded) { mainActivityX.getString(R.string.profile_action_error,
                        source?.user?.id ?: app.packageInfo.profileId, saved.message) }
                }
            } catch (e: CancellationException) {
                result = ActionResult(app, null, mainActivityX.getString(R.string.backupFailure), false)
                throw e
            } catch (e: Exception) {
                result = ActionResult(app, null, e.localizedMessage ?: e.toString(), false)
            } finally { NeoApp.wakelock(false) }
        }
        NeoApp.addInfoLogText(
            "backup: ${app.packageName}: ${(time / 1000 + 0.5).toInt()} sec"
        )

        return result
    }
}
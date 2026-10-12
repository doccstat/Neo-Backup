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
import com.machiav3lli.backup.manager.handler.ShellCommands
import com.machiav3lli.backup.manager.profiles.ProfileBackupBackend
import com.machiav3lli.backup.manager.profiles.ProfileBatch
import com.machiav3lli.backup.manager.profiles.ProfileDiscovery
import com.machiav3lli.backup.utils.ProfileData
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
    setInfoBar: (String) -> Unit,
) : BaseActionTask(
    appInfo, oAndBackupX, shellHandler, backupMode,
    BackupRestoreHelper.ActionType.BACKUP, setInfoBar,
) {
    private val profiles = profileModes.toMap()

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
                if (profiles.isNotEmpty()) {
                    check(ShellCommands.currentProfile == 0) { "Other-profile backups require Neo in user 0" }
                    val batch = ProfileBatch.backupApp(app.packageName, profiles)
                    val backend = ProfileBackupBackend(mainActivityX)
                    batch.execute(
                        current = ProfileDiscovery(mainActivityX)::current,
                        backup = { target -> backend.backup(target, ProfileData.fromMode(profiles.getValue(target))) },
                        restore = { _, _ -> error("Unexpected restore in backup request") },
                        progress = { _, _ -> },
                    )
                }
                currentCoroutineContext().ensureActive()
                result = if (mode != MODE_UNSET) BackupRestoreHelper.backup(mainActivityX, null, shellHandler, app, mode)
                    else ActionResult(app, null, "", true)
            } catch (e: CancellationException) {
                result = ActionResult(app, null, "Backup interrupted; earlier selected copies may have completed", false)
                throw e
            } catch (e: Exception) {
                result = ActionResult(app, null, "Backup stopped; earlier selected copies may have completed: ${e.message}", false)
            } finally { NeoApp.wakelock(false) }
        }
        NeoApp.addInfoLogText(
            "backup: ${app.packageName}: ${(time / 1000 + 0.5).toInt()} sec"
        )

        return result
    }
}
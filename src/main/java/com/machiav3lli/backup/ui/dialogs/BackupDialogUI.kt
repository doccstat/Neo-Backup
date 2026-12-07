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
package com.machiav3lli.backup.ui.dialogs

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.machiav3lli.backup.MODE_APK
import com.machiav3lli.backup.MODE_DATA
import com.machiav3lli.backup.MODE_UNSET
import com.machiav3lli.backup.R
import com.machiav3lli.backup.batchModesSequence
import com.machiav3lli.backup.data.dbs.entity.AppInfo
import com.machiav3lli.backup.data.entity.Package
import com.machiav3lli.backup.manager.handler.ShellCommands.Companion.currentProfile
import com.machiav3lli.backup.utils.ProfileTarget
import com.machiav3lli.backup.utils.backupModeIfActive
import com.machiav3lli.backup.utils.modeToString
import kotlinx.collections.immutable.toPersistentList
import kotlinx.collections.immutable.toPersistentMap

@Composable
fun BackupDialogUI(
    appPackage: Package,
    openDialogCustom: MutableState<Boolean>,
    otherProfiles: List<ProfileTarget>,
    profileMessage: String,
    onAction: (mode: Int, profiles: Map<ProfileTarget, Int>) -> Unit,
) {
    val context = LocalContext.current
    val info = appPackage.packageInfo
    val currentModes = batchModesSequence.filter { mode ->
        when {
            appPackage.isSpecial -> mode == MODE_DATA
            mode == MODE_APK -> info is AppInfo && !info.apkDir.isNullOrEmpty()
            else -> true
        }
    }
    val previous = appPackage.backupsNewestFirst.firstOrNull { it.profileId == currentProfile }
    val selectedMode = currentModes.filter { mode -> backupModeIfActive(mode) == mode &&
        (if (mode == MODE_DATA) previous?.hasAppData else previous?.hasMode(mode)) != false }

    val entries = buildMap<Pair<ProfileTarget?, Int>, String> {
        if (appPackage.isInstalled) currentModes.forEach { mode ->
            val label = modeToString(context, mode)
            put(null to mode, if (otherProfiles.isEmpty()) label else stringResource(R.string.profile_backup_option,
                label, stringResource(R.string.profile_current), currentProfile))
        }
        otherProfiles.forEach { target ->
            batchModesSequence.forEach { mode ->
                put(target to mode, stringResource(R.string.profile_backup_option,
                    modeToString(context, mode), target.user.name, target.user.id))
            }
        }
    }
    MultiSelectionDialogUI(
        titleText = appPackage.packageLabel,
        entryMap = entries.toPersistentMap(),
        selectedItems = entries.keys.filter { it.first == null && it.second in selectedMode }.toPersistentList(),
        openDialogCustom = openDialogCustom,
        messageText = listOf(profileMessage,
            if (otherProfiles.isNotEmpty()) stringResource(R.string.profile_backup_notice) else "")
            .filter { it.isNotBlank() }.joinToString("\n"),
    ) { selected ->
        val ownerMode = selected.filter { it.first == null }.fold(MODE_UNSET) { bits, choice -> bits or choice.second }
        val profiles = selected.filter { it.first != null }.groupBy { requireNotNull(it.first) }
            .mapValues { (_, choices) -> choices.fold(MODE_UNSET) { bits, choice -> bits or choice.second } }
        if (ownerMode != MODE_UNSET || profiles.isNotEmpty()) onAction(ownerMode, profiles)
    }
}
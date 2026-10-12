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
import com.machiav3lli.backup.MODE_DATA_DE
import com.machiav3lli.backup.MODE_DATA_EXT
import com.machiav3lli.backup.MODE_DATA_MEDIA
import com.machiav3lli.backup.MODE_DATA_OBB
import com.machiav3lli.backup.MODE_UNSET
import com.machiav3lli.backup.R
import com.machiav3lli.backup.batchModesSequence
import com.machiav3lli.backup.data.dbs.entity.AppInfo
import com.machiav3lli.backup.data.entity.Package
import com.machiav3lli.backup.utils.ProfileData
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

    val modePairs = mutableMapOf<Int, String>()
    val possibleModes = batchModesSequence.toMutableList()

    val selectedMode = mutableSetOf<Int>()

    val pi = appPackage.packageInfo
    val showApkBtn = pi is AppInfo && pi.apkDir?.isNotEmpty() == true
    if (showApkBtn) {
        modePairs[MODE_APK] = stringResource(R.string.radio_apk)
    } else {
        possibleModes.remove(MODE_APK)
    }
    modePairs[MODE_DATA] = stringResource(R.string.radio_data)
    if (appPackage.isSpecial) {
        possibleModes.remove(MODE_DATA_DE)
        possibleModes.remove(MODE_DATA_EXT)
        possibleModes.remove(MODE_DATA_OBB)
        possibleModes.remove(MODE_DATA_MEDIA)
    } else {
        modePairs[MODE_DATA_DE] = stringResource(R.string.radio_deviceprotecteddata)
        modePairs[MODE_DATA_EXT] = stringResource(R.string.radio_externaldata)
        modePairs[MODE_DATA_OBB] = stringResource(R.string.radio_obbdata)
        modePairs[MODE_DATA_MEDIA] = stringResource(R.string.radio_mediadata)
    }

    possibleModes.forEach { mode -> // TODO reusing mode of last backup?
        val activeMode = backupModeIfActive(mode)
        selectedMode.add(
            if (appPackage.latestBackup?.hasMode(mode) != false)
                activeMode
            else MODE_UNSET
        )
    }

    val entries = modePairs.mapKeys { (mode, _) -> Pair<ProfileTarget?, Int>(null, mode) }.toMutableMap()
    otherProfiles.forEach { target ->
        ProfileData.entries.forEach { kind ->
            entries[target to kind.mode] = stringResource(R.string.profile_backup_option,
                modeToString(context, kind.mode), target.user.name, target.user.id)
        }
    }
    MultiSelectionDialogUI(
        titleText = appPackage.packageLabel,
        entryMap = entries.toPersistentMap(),
        selectedItems = selectedMode.filter { it != MODE_UNSET }.map { Pair<ProfileTarget?, Int>(null, it) }.toPersistentList(),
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
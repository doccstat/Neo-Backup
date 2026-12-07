/* Copyright (C) 2020 Antonios Hazim. SPDX-License-Identifier: AGPL-3.0-or-later */
package com.machiav3lli.backup.ui.dialogs

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.machiav3lli.backup.MODE_APK
import com.machiav3lli.backup.R
import com.machiav3lli.backup.data.dbs.entity.Backup
import com.machiav3lli.backup.data.entity.Package
import com.machiav3lli.backup.manager.handler.ShellCommands.Companion.currentProfile
import com.machiav3lli.backup.manager.profiles.ProfileSnapshot
import com.machiav3lli.backup.manager.profiles.profileData
import com.machiav3lli.backup.ui.compose.component.DialogNegativeButton
import com.machiav3lli.backup.ui.compose.component.DialogPositiveButton
import com.machiav3lli.backup.ui.compose.component.MultiSelectionListItem
import com.machiav3lli.backup.ui.compose.component.SelectableRow
import com.machiav3lli.backup.utils.ProfileRules
import com.machiav3lli.backup.utils.ProfileTarget
import com.machiav3lli.backup.utils.modesToString
import com.machiav3lli.backup.utils.isPGPModeEnabled
import com.machiav3lli.backup.utils.getFormattedDate

@Composable
fun RestoreDialogUI(
    appPackage: Package,
    backup: Backup? = null,
    snapshot: ProfileSnapshot? = null,
    targets: List<ProfileTarget> = emptyList(),
    profileMessage: String = "",
    openDialogCustom: MutableState<Boolean>,
    onAction: (mode: Int, target: ProfileTarget?, password: String?) -> Unit,
) {
    require((backup != null) xor (snapshot != null))
    val context = LocalContext.current
    val allowCurrent = backup != null && (appPackage.isInstalled || appPackage.isSpecial || backup.hasApk)
    val kinds = snapshot?.archives?.map { it.kind }?.toSet() ?: backup!!.profileData()
    val available = kinds.fold(0) { mask, kind -> mask or kind.mode } or
        (if (backup?.hasApk == true) MODE_APK else 0)
    var mode by remember { mutableStateOf(available) }
    var destination by remember { mutableStateOf<ProfileTarget?>(null) }
    var confirmed by remember { mutableStateOf<Pair<Int, ProfileTarget?>?>(null) }
    val candidates = targets.filter { target ->
        kinds.isNotEmpty() && (snapshot != null || target.user.id != currentProfile) && runCatching {
            if (snapshot != null) ProfileRules.requireRestore(snapshot.target, target)
            else ProfileRules.requireRestoreApp(backup!!.packageName, target)
        }.isSuccess
    }
    val source = if (snapshot != null) "${stringResource(R.string.profile_backup_title, snapshot.target.user.name, snapshot.target.user.id)}\n${snapshot.created}"
        else "${stringResource(R.string.profile_user, backup!!.profileId)}\n${backup.backupDate.getFormattedDate(true)}"
    var usePassword by remember { mutableStateOf(false) }
    val passwordState = rememberTextFieldState()
    val choice = confirmed
    if (choice != null) {
        val (selectedMode, target) = choice
        ActionsDialogUI(
            titleText = stringResource(R.string.profile_confirm_restore),
            messageText = "${appPackage.packageLabel}\n${stringResource(R.string.profile_source)}: $source\n\n" +
                "${stringResource(R.string.profile_destination)}: " +
                (target?.let { stringResource(R.string.profile_identity, it.user.name, it.user.id, it.user.serial, it.uid) }
                    ?: stringResource(R.string.profile_user, currentProfile)) + "\n${modesToString(context, kinds.filter { selectedMode and it.mode != 0 }.map { it.mode } +
                    if (selectedMode and MODE_APK != 0) listOf(MODE_APK) else emptyList())}\n\n" +
                stringResource(R.string.profile_restore_warning) +
                (if (selectedMode and MODE_APK == 0 && (target?.versionCode ?: appPackage.versionCode.toLong()) <
                    (snapshot?.target?.versionCode ?: backup!!.versionCode.toLong())) "\n${stringResource(R.string.profile_older_destination)}" else "") +
                (if (selectedMode and MODE_APK != 0) "\n\n${stringResource(R.string.profile_apk_warning)}" else ""),
            onDismiss = { openDialogCustom.value = false },
            primaryText = stringResource(R.string.restore),
            primaryAction = {
                onAction(selectedMode, target, passwordState.text.toString().takeIf { usePassword && it.isNotBlank() })
            },
        )
        return
    }

    Card(
        modifier = Modifier.padding(8.dp), shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(appPackage.packageLabel, style = MaterialTheme.typography.titleLarge)
            Column(Modifier.weight(1f, false).verticalScroll(rememberScrollState())) {
                Text("${stringResource(R.string.profile_source)}: $source", style = MaterialTheme.typography.bodySmall)
                Text(stringResource(R.string.profile_destination), style = MaterialTheme.typography.titleMedium)
                if (allowCurrent) SelectableRow(
                    title = stringResource(R.string.profile_backup_title, stringResource(R.string.profile_current), currentProfile),
                    selectedState = destination == null,
                ) { destination = null }
                candidates.forEach { target ->
                    SelectableRow(
                        title = stringResource(R.string.profile_backup_title, target.user.name, target.user.id),
                        selectedState = destination == target,
                    ) {
                        destination = target
                        mode = mode and MODE_APK.inv()
                    }
                }
                if (profileMessage.isNotBlank()) Text(profileMessage, style = MaterialTheme.typography.bodySmall)
                if (!allowCurrent && candidates.isEmpty() && profileMessage.isBlank()) Text(stringResource(R.string.profile_no_destination))
                if (backup?.hasApk == true && destination == null) MultiSelectionListItem(
                    text = stringResource(R.string.radio_apk), isChecked = mode and MODE_APK != 0,
                ) { checked -> mode = if (checked) mode or MODE_APK else mode and MODE_APK.inv() }
                kinds.forEach { kind ->
                    MultiSelectionListItem(text = modesToString(context, listOf(kind.mode)), isChecked = mode and kind.mode != 0) {
                        checked -> mode = if (checked) mode or kind.mode else mode and kind.mode.inv()
                    }
                }
                if (backup?.isEncrypted == true && !isPGPModeEnabled()) RestorePasswordField(passwordState, usePassword) {
                    usePassword = it
                    if (!it) passwordState.clearText()
                }
                if (candidates.isNotEmpty()) Text(stringResource(R.string.profile_data_destination_notice), style = MaterialTheme.typography.bodySmall)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                DialogNegativeButton(text = stringResource(R.string.dialogCancel)) { openDialogCustom.value = false }
                DialogPositiveButton(
                    text = stringResource(R.string.restore),
                    enabled = mode != 0 && (if (snapshot != null) destination != null && destination in candidates
                        else (destination == null && (appPackage.isInstalled || appPackage.isSpecial || mode and MODE_APK != 0)) ||
                            destination in candidates),
                ) {
                    val current = if (mode and MODE_APK == 0 && allowCurrent) targets.singleOrNull { it.user.id == currentProfile } else null
                    confirmed = mode to (destination ?: current)
                }
            }
        }
    }
}

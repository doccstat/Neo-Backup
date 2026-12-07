/* Copyright (C) 2020 Antonios Hazim. SPDX-License-Identifier: AGPL-3.0-or-later */
package com.machiav3lli.backup.ui.dialogs

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.clearText
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.machiav3lli.backup.R
import com.machiav3lli.backup.ui.compose.component.CheckChip
import com.machiav3lli.backup.ui.compose.component.RoundButton
import com.machiav3lli.backup.ui.compose.icons.Phosphor
import com.machiav3lli.backup.ui.compose.icons.phosphor.Eye
import com.machiav3lli.backup.ui.compose.icons.phosphor.EyeSlash
import com.machiav3lli.backup.ui.compose.icons.phosphor.X

@Composable
internal fun RestorePasswordField(passwordState: TextFieldState, expanded: Boolean, onToggle: (Boolean) -> Unit) {
    var visible by remember { mutableStateOf(false) }
    val rejectControlChars = remember {
        InputTransformation {
            if (RE_finishChars.containsMatchIn(asCharSequence()) || RE_jumpChars.containsMatchIn(asCharSequence()))
                revertAllChanges()
        }
    }
    LaunchedEffect(expanded) { if (!expanded) visible = false }
    Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp)) {
        CheckChip(modifier = Modifier.fillMaxWidth(), checked = expanded, textId = R.string.restore_password_override,
            checkedTextId = R.string.restore_password_override, onCheckedChange = onToggle)
        AnimatedVisibility(visible = expanded) {
            OutlinedSecureTextField(
                modifier = Modifier.fillMaxWidth(), state = passwordState,
                colors = OutlinedTextFieldDefaults.colors(), shape = MaterialTheme.shapes.medium,
                textObfuscationMode = if (visible) TextObfuscationMode.Visible else TextObfuscationMode.Hidden,
                inputTransformation = rejectControlChars,
                keyboardOptions = KeyboardOptions.Default.copy(imeAction = ImeAction.Done,
                    keyboardType = if (visible) KeyboardType.PasswordVisible else KeyboardType.Password),
                supportingText = { Text(stringResource(R.string.restore_password_override_summary)) },
                trailingIcon = {
                    Row {
                        RoundButton(icon = if (visible) Phosphor.Eye else Phosphor.EyeSlash,
                            description = stringResource(R.string.prefs_password)) { visible = !visible }
                        RoundButton(icon = Phosphor.X, description = stringResource(R.string.dialogUndo)) { passwordState.clearText() }
                    }
                },
            )
        }
    }
}

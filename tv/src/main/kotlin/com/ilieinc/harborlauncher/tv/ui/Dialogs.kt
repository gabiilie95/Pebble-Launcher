package com.ilieinc.harborlauncher.tv.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.tv.material3.Button
import androidx.tv.material3.ListItem
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.OutlinedButton
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import com.ilieinc.harborlauncher.sync.core.AccountState
import com.ilieinc.harborlauncher.sync.core.FormFactor
import com.ilieinc.harborlauncher.tv.R

/** One choice in a [ChoiceDialog]. */
data class Choice(val label: String, val summary: String? = null, val selected: Boolean = false, val icon: ImageVector? = null, val onPick: () -> Unit)

/** A short list of choices, used for app options and the group pickers. */
@Composable
fun ChoiceDialog(title: String, choices: List<Choice>, onDismiss: () -> Unit, keepOpen: Boolean = false) {
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier.width(460.dp).freshSelect(),
            shape = RoundedCornerShape(24.dp),
            colors = androidx.tv.material3.SurfaceDefaults.colors(containerColor = MaterialTheme.colorScheme.surface),
        ) {
            Column(Modifier.padding(20.dp)) {
                Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(start = 12.dp, bottom = 12.dp))
                LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(choices.size) { i ->
                        val choice = choices[i]
                        ListItem(
                            selected = false,
                            onClick = {
                                if (!keepOpen) onDismiss()
                                choice.onPick()
                            },
                            headlineContent = { Text(choice.label) },
                            supportingContent = choice.summary?.let { { Text(it) } },
                            leadingContent = {
                                val icon = choice.icon
                                if (icon != null) {
                                    Image(icon, contentDescription = null, colorFilter = ColorFilter.tint(LocalContentColor.current))
                                } else {
                                    SelectedDot(choice.selected)
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .then(if (i == 0) Modifier.focusRequester(first) else Modifier),
                        )
                    }
                }
            }
        }
    }
}

/** The TV groups to pick from: TV groups first, then the others (mixing is allowed, as on phones). */
@Composable
fun groupChoices(account: AccountState, currentId: String?, onPick: (String) -> Unit): List<Choice> {
    val tvLabel = stringResource(R.string.tv_kind_tv)
    val otherLabel = stringResource(R.string.tv_kind_other)
    return account.groups
        .sortedWith(compareByDescending<com.ilieinc.harborlauncher.sync.core.SyncGroup> { FormFactor.TV in groupKinds(account, it.id) }.thenBy { it.name.lowercase() })
        .map { group ->
            val kinds = groupKinds(account, group.id)
            val summary = when {
                kinds.isEmpty() -> null
                FormFactor.TV in kinds && kinds.size == 1 -> tvLabel
                FormFactor.TV in kinds -> "$tvLabel, ${otherLabel.lowercase()}"
                else -> otherLabel
            }
            Choice(group.name, summary, group.id == currentId) { onPick(group.id) }
        }
}

/** Email and password sign-in, the fallback when Google sign-in is not available on this TV. */
@Composable
fun EmailSignInDialog(error: String?, busy: Boolean, onSubmit: (email: String, password: String, create: Boolean) -> Unit, onDismiss: () -> Unit) {
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier.width(520.dp),
            shape = RoundedCornerShape(24.dp),
            colors = androidx.tv.material3.SurfaceDefaults.colors(containerColor = MaterialTheme.colorScheme.surface),
        ) {
            Column(Modifier.padding(28.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text(stringResource(R.string.tv_sign_in_email_title), style = MaterialTheme.typography.titleLarge)
                Field(stringResource(R.string.tv_email), email, { email = it }, KeyboardType.Email, false, focusRequester = first)
                Field(stringResource(R.string.tv_password), password, { password = it }, KeyboardType.Password, true)
                if (error != null) Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(onClick = { if (!busy) onSubmit(email, password, false) }) { Text(stringResource(R.string.tv_sign_in)) }
                    OutlinedButton(onClick = { if (!busy) onSubmit(email, password, true) }) { Text(stringResource(R.string.tv_create_account)) }
                    OutlinedButton(onClick = onDismiss) { Text(stringResource(R.string.tv_cancel)) }
                }
            }
        }
    }
}

@Composable
internal fun Field(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    type: KeyboardType,
    secret: Boolean,
    modifier: Modifier = Modifier,
    focusRequester: FocusRequester? = null,
) {
    var focused by remember { mutableStateOf(false) }
    val scheme = MaterialTheme.colorScheme
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = scheme.onSurfaceVariant)
        BasicTextField(
            value = value,
            onValueChange = onChange,
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = type),
            visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = scheme.onSurface),
            cursorBrush = SolidColor(scheme.primary),
            modifier = Modifier
                .fillMaxWidth()
                .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
                .onFocusChanged { focused = it.isFocused }
                .background(if (focused) scheme.primary.copy(alpha = 0.18f) else scheme.surfaceVariant, RoundedCornerShape(10.dp))
                .padding(horizontal = 14.dp, vertical = 12.dp),
        )
    }
}

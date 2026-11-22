package de.dasdarki.atoll.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.text.format.DateFormat
import android.text.format.DateUtils
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.dasdarki.atoll.R
import de.dasdarki.atoll.sync.Choice
import de.dasdarki.atoll.sync.Device
import de.dasdarki.atoll.sync.KeyState
import de.dasdarki.atoll.sync.SyncManager
import de.dasdarki.atoll.sync.SyncMode
import java.util.Date

/** What a confirmation of the sync section is about. */
private sealed interface SyncConfirm {
    data object Mirror : SyncConfirm

    data object Reset : SyncConfirm

    data class Forget(val device: Device) : SyncConfirm
}

@Composable
fun SyncSection(sync: SyncManager, onChoose: () -> Unit) {
    val status by sync.status.collectAsState()
    var confirm by remember { mutableStateOf<SyncConfirm?>(null) }

    Text(
        stringResource(R.string.sync).uppercase(),
        color = AtollColors.TextFaint,
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(top = 16.dp, bottom = 8.dp),
    )
    when (val key = status.key) {
        KeyState.Unknown -> {}
        KeyState.Checking -> Busy(stringResource(R.string.sync_checking))
        is KeyState.Unreachable -> {
            Muted(stringResource(R.string.sync_unreachable, key.reason))
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = sync::checkKey) { Text(stringResource(R.string.sync_retry)) }
        }
        KeyState.Missing -> SetUp(sync)
        is KeyState.Locked -> Unlock(sync) { confirm = SyncConfirm.Reset }
        KeyState.Working -> Busy(stringResource(R.string.sync_working))
        KeyState.Ready -> Ready(sync, onChoose) { confirm = it }
    }
    status.error?.let {
        Spacer(Modifier.height(8.dp))
        Text(it, color = AtollColors.Danger, fontSize = 13.sp)
    }

    when (val current = confirm) {
        null -> {}
        SyncConfirm.Mirror -> ConfirmDialog(
            stringResource(R.string.sync_mirror_title),
            stringResource(R.string.sync_mirror_message),
            stringResource(R.string.sync_fetch),
            { confirm = null },
        ) {
            sync.mirror()
            confirm = null
        }
        SyncConfirm.Reset -> ConfirmDialog(
            stringResource(R.string.sync_reset_title),
            stringResource(R.string.sync_reset_message),
            stringResource(R.string.sync_reset_confirm),
            { confirm = null },
        ) {
            sync.reset()
            confirm = null
        }
        is SyncConfirm.Forget -> ConfirmDialog(
            stringResource(R.string.sync_forget_title),
            stringResource(R.string.sync_forget_message, current.device.name),
            stringResource(R.string.sync_forget_device),
            { confirm = null },
        ) {
            sync.forgetDevice(current.device.id)
            confirm = null
        }
    }
}

@Composable
private fun SetUp(sync: SyncManager) {
    var passphrase by remember { mutableStateOf("") }
    var repeated by remember { mutableStateOf("") }
    Muted(stringResource(R.string.sync_set_up_detail))
    Spacer(Modifier.height(8.dp))
    SecretField(passphrase, { passphrase = it }, stringResource(R.string.sync_passphrase))
    SecretField(repeated, { repeated = it }, stringResource(R.string.sync_passphrase_repeat)) { sync.setUp(passphrase, repeated) }
    Spacer(Modifier.height(8.dp))
    Button(onClick = { sync.setUp(passphrase, repeated) }) { Text(stringResource(R.string.sync_set_up)) }
}

@Composable
private fun Unlock(sync: SyncManager, onReset: () -> Unit) {
    var secret by remember { mutableStateOf("") }
    Muted(stringResource(R.string.sync_locked_detail))
    Spacer(Modifier.height(8.dp))
    SecretField(secret, { secret = it }, stringResource(R.string.sync_secret)) { sync.unlock(secret) }
    Spacer(Modifier.height(8.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = { sync.unlock(secret) }) { Text(stringResource(R.string.sync_unlock)) }
        OutlinedButton(onClick = onReset) { Text(stringResource(R.string.sync_reset), color = AtollColors.Danger) }
    }
}

@Composable
private fun Ready(sync: SyncManager, onChoose: () -> Unit, onConfirm: (SyncConfirm) -> Unit) {
    val context = LocalContext.current
    val status by sync.status.collectAsState()
    var mode by remember { mutableStateOf(sync.mode) }
    var name by remember { mutableStateOf(sync.deviceName) }
    var changing by remember { mutableStateOf(false) }
    var passphrase by remember { mutableStateOf("") }
    var repeated by remember { mutableStateOf("") }

    status.recoveryKey?.let { recovery ->
        Column(
            Modifier
                .fillMaxWidth()
                .background(AtollColors.Surface, RoundedCornerShape(8.dp))
                .padding(12.dp),
        ) {
            Muted(stringResource(R.string.sync_recovery_detail))
            Spacer(Modifier.height(8.dp))
            Text(recovery, fontFamily = FontFamily.Monospace, fontSize = 14.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { copy(context, recovery) }) { Text(stringResource(R.string.copy)) }
                TextButton(onClick = sync::hideRecoveryKey) { Text(stringResource(R.string.hide)) }
            }
        }
        Spacer(Modifier.height(12.dp))
    }

    Muted(statusText(status.lastSynced, status.failure, status.choice != null, mode))
    Spacer(Modifier.height(8.dp))
    if (status.choice != null) {
        Button(onClick = onChoose) { Text(stringResource(R.string.sync_decide)) }
    } else if (status.running) {
        OutlinedButton(onClick = { sync.syncNow() }) { Text(stringResource(R.string.sync_now)) }
    }
    Spacer(Modifier.height(8.dp))
    listOf(
        Triple(SyncMode.ReadWrite, R.string.sync_mode_read_write, R.string.sync_mode_read_write_detail),
        Triple(SyncMode.Read, R.string.sync_mode_read, R.string.sync_mode_read_detail),
        Triple(SyncMode.ReadOnDemand, R.string.sync_mode_on_demand, R.string.sync_mode_on_demand_detail),
        Triple(SyncMode.Off, R.string.sync_mode_off, R.string.sync_mode_off_detail),
    ).forEach { (option, label, detail) ->
        Row(
            Modifier
                .fillMaxWidth()
                .clickable {
                    mode = option
                    sync.setMode(option)
                }
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(selected = mode == option, onClick = null)
            Spacer(Modifier.size(12.dp))
            Column {
                Text(stringResource(label))
                Text(stringResource(detail), color = AtollColors.TextFaint, fontSize = 12.sp)
            }
        }
    }
    if (status.running) {
        Spacer(Modifier.height(8.dp))
        OutlinedButton(onClick = { onConfirm(SyncConfirm.Mirror) }) { Text(stringResource(R.string.sync_mirror)) }
    }

    Subtitle(stringResource(R.string.sync_devices))
    OutlinedTextField(
        value = name,
        onValueChange = {
            name = it
            sync.setDeviceName(it)
        },
        label = { Text(stringResource(R.string.sync_device_name)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { sync.sendDeviceName() }),
        modifier = Modifier.fillMaxWidth().onFocusChanged { if (!it.isFocused) sync.sendDeviceName() },
    )
    status.devices.forEach { device ->
        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(device.name)
                Text(deviceDetail(device), color = AtollColors.TextFaint, fontSize = 12.sp)
            }
            if (!device.current) {
                TextButton(onClick = { onConfirm(SyncConfirm.Forget(device)) }) {
                    Text(stringResource(R.string.sync_forget_device))
                }
            }
        }
    }

    Subtitle(stringResource(R.string.sync_key))
    if (changing) {
        val changed = stringResource(R.string.sync_passphrase_changed)
        SecretField(passphrase, { passphrase = it }, stringResource(R.string.sync_new_passphrase))
        SecretField(repeated, { repeated = it }, stringResource(R.string.sync_new_passphrase_repeat))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                sync.changePassphrase(passphrase, repeated) {
                    changing = false
                    passphrase = ""
                    repeated = ""
                    Toast.makeText(context, changed, Toast.LENGTH_SHORT).show()
                }
            }) { Text(stringResource(R.string.sync_save)) }
            OutlinedButton(onClick = { changing = false }) { Text(stringResource(R.string.cancel)) }
        }
    } else {
        OutlinedButton(onClick = { changing = true }) { Text(stringResource(R.string.sync_change_passphrase)) }
    }
    Spacer(Modifier.height(8.dp))
    OutlinedButton(onClick = sync::showRecoveryKey) { Text(stringResource(R.string.sync_show_recovery)) }
    Spacer(Modifier.height(8.dp))
    OutlinedButton(onClick = { onConfirm(SyncConfirm.Reset) }) {
        Text(stringResource(R.string.sync_reset), color = AtollColors.Danger)
    }
}

/** Asks how this device and the server come together the first time, then once more before replacing. */
@Composable
fun SyncChoiceDialog(choice: Pair<Int, Int>, onDismiss: () -> Unit, onChoose: (Choice) -> Unit) {
    var replacing by remember { mutableStateOf<Choice?>(null) }
    val pending = replacing
    if (pending != null) {
        ConfirmDialog(
            stringResource(R.string.sync_replace_title),
            stringResource(if (pending == Choice.TakeServer) R.string.sync_take_server_message else R.string.sync_upload_message),
            stringResource(R.string.sync_replace),
            { replacing = null },
        ) { onChoose(pending) }
        return
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.sync_choice_title)) },
        text = { Text(stringResource(R.string.sync_choice_message, choice.first, choice.second)) },
        confirmButton = {
            Column(horizontalAlignment = Alignment.End) {
                TextButton(onClick = { onChoose(Choice.Merge) }) { Text(stringResource(R.string.sync_merge)) }
                TextButton(onClick = { replacing = Choice.TakeServer }) { Text(stringResource(R.string.sync_take_server)) }
                TextButton(onClick = { replacing = Choice.Upload }) { Text(stringResource(R.string.sync_upload)) }
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
            }
        },
    )
}

@Composable
private fun statusText(lastSynced: Long?, failure: String?, choosing: Boolean, mode: SyncMode): String {
    val context = LocalContext.current
    return when {
        mode == SyncMode.Off -> stringResource(R.string.sync_status_off)
        choosing -> stringResource(R.string.sync_status_choice)
        failure != null -> stringResource(R.string.sync_status_failed, failure)
        lastSynced != null -> stringResource(R.string.sync_status_synced, DateFormat.getTimeFormat(context).format(Date(lastSynced)))
        mode == SyncMode.ReadOnDemand -> stringResource(R.string.sync_status_on_demand)
        else -> stringResource(R.string.sync_status_waiting)
    }
}

@Composable
private fun deviceDetail(device: Device): String {
    if (device.current) return stringResource(R.string.sync_this_device)
    val platform = if (device.platform == "android") "Android" else "Desktop"
    val seen = DateUtils.getRelativeTimeSpanString(device.lastSeenAt, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS)
    return stringResource(R.string.sync_device_seen, platform, seen)
}

@Composable
private fun SecretField(value: String, onChange: (String) -> Unit, label: String, onDone: (() -> Unit)? = null) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(
            keyboardType = KeyboardType.Password,
            imeAction = if (onDone != null) ImeAction.Done else ImeAction.Next,
        ),
        keyboardActions = KeyboardActions(onDone = { onDone?.invoke() }),
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun Busy(text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
        Spacer(Modifier.size(12.dp))
        Muted(text)
    }
}

@Composable
private fun Muted(text: String) {
    Text(text, color = AtollColors.TextMuted, fontSize = 14.sp)
}

@Composable
private fun Subtitle(text: String) {
    Text(
        text.uppercase(),
        color = AtollColors.TextFaint,
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(top = 20.dp, bottom = 8.dp),
    )
}

private fun copy(context: Context, text: String) {
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Atoll", text))
    Toast.makeText(context, context.getString(R.string.copied), Toast.LENGTH_SHORT).show()
}

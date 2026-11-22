package de.dasdarki.atoll.ui

import android.text.format.DateFormat
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.dasdarki.atoll.R
import java.util.Date

@Composable
fun BlockerSection(model: BrowserModel) {
    val context = LocalContext.current
    val state by model.blocker.state.collectAsState()
    var enabled by remember { mutableStateOf(model.blockerEnabled()) }
    Title(stringResource(R.string.blocker))
    Toggle(stringResource(R.string.blocker_toggle), stringResource(R.string.blocker_detail), enabled) {
        enabled = it
        model.setBlockerEnabled(it)
    }
    val updated = state.updatedAt?.let { DateFormat.getDateFormat(context).format(Date(it)) }
    Text(
        when {
            state.updating -> stringResource(R.string.blocker_updating)
            state.failed -> stringResource(R.string.blocker_failed)
            updated != null -> stringResource(R.string.blocker_status, state.hosts, updated)
            else -> stringResource(R.string.blocker_none)
        },
        color = AtollColors.TextFaint,
        fontSize = 12.sp,
    )
    Spacer(Modifier.height(8.dp))
    OutlinedButton(onClick = model.blocker::update, enabled = !state.updating) {
        Text(stringResource(R.string.blocker_update))
    }
}

@Composable
fun HideSection(model: BrowserModel, canLock: Boolean, onEnableLock: () -> Unit) {
    val protect by model.protectContent.collectAsState()
    val lock by model.appLock.collectAsState()
    Title(stringResource(R.string.hiding))
    Toggle(stringResource(R.string.protect_content), stringResource(R.string.protect_content_detail), protect, onChange = model::setProtectContent)
    Toggle(
        stringResource(R.string.app_lock),
        stringResource(if (canLock) R.string.app_lock_detail else R.string.app_lock_unavailable),
        lock,
        enabled = canLock || lock,
    ) { wanted -> if (wanted) onEnableLock() else model.setAppLock(false) }
}

@Composable
private fun Title(text: String) {
    Text(
        text.uppercase(),
        color = AtollColors.TextFaint,
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(top = 16.dp, bottom = 8.dp),
    )
}

@Composable
private fun Toggle(title: String, detail: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(enabled = enabled) { onChange(!checked) }.padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title)
            Text(detail, color = AtollColors.TextFaint, fontSize = 12.sp)
        }
        Spacer(Modifier.size(12.dp))
        Switch(checked = checked, onCheckedChange = onChange, enabled = enabled)
    }
}

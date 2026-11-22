package de.dasdarki.atoll.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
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
import de.dasdarki.atoll.SearchEngines
import de.dasdarki.atoll.account.AccountState

@Composable
fun SettingsScreen(model: BrowserModel, canLock: Boolean, onEnableLock: () -> Unit) {
    Column(Modifier.fillMaxSize().background(AtollColors.Background)) {
        Row(
            Modifier.fillMaxWidth().background(AtollColors.Chrome).padding(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = { model.show(Screen.Browser) }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back))
            }
            Text(stringResource(R.string.settings), fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
            AccountSection(model)
            if (model.account.state.collectAsState().value is AccountState.SignedIn) {
                SyncSection(model.sync) { model.chooseSync() }
            }
            HorizontalDivider(Modifier.padding(vertical = 16.dp), color = AtollColors.Border)
            SearchSection(model)
            HorizontalDivider(Modifier.padding(vertical = 16.dp), color = AtollColors.Border)
            BlockerSection(model)
            HorizontalDivider(Modifier.padding(vertical = 16.dp), color = AtollColors.Border)
            HideSection(model, canLock, onEnableLock)
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text.uppercase(),
        color = AtollColors.TextFaint,
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(top = 16.dp, bottom = 8.dp),
    )
}

@Composable
private fun AccountSection(model: BrowserModel) {
    val context = LocalContext.current
    val state by model.account.state.collectAsState()
    val error by model.account.error.collectAsState()
    var server by remember { mutableStateOf(model.syncServer()) }

    SectionTitle(stringResource(R.string.account))
    when (val current = state) {
        AccountState.SignedOut -> {
            Text(stringResource(R.string.signed_out_detail), color = AtollColors.TextMuted)
            Spacer(Modifier.height(12.dp))
            Button(onClick = {
                model.setSyncServer(server)
                model.account.signIn(context) { url -> model.openInNewTab(url) }
            }) { Text(stringResource(R.string.sign_in)) }
        }
        AccountState.Checking -> Row(verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            Spacer(Modifier.size(12.dp))
            Text(stringResource(R.string.checking_sign_in), color = AtollColors.TextMuted)
        }
        AccountState.SigningIn -> {
            Text(stringResource(R.string.signing_in_detail), color = AtollColors.TextMuted)
            Spacer(Modifier.height(12.dp))
            OutlinedButton(onClick = { model.account.cancelSignIn() }) { Text(stringResource(R.string.cancel)) }
        }
        is AccountState.SignedIn -> {
            Text(current.name ?: stringResource(R.string.signed_in), fontWeight = FontWeight.SemiBold)
            Text(
                current.name?.let { stringResource(R.string.signed_in_at, host(model.syncServer())) }
                    ?: stringResource(R.string.signed_in_offline, host(model.syncServer())),
                color = AtollColors.TextMuted,
                fontSize = 13.sp,
            )
            Spacer(Modifier.height(12.dp))
            OutlinedButton(onClick = { model.account.signOut() }) { Text(stringResource(R.string.sign_out)) }
        }
    }
    error?.let {
        Spacer(Modifier.height(8.dp))
        Text(stringResource(R.string.sign_in_failed, it), color = AtollColors.Danger, fontSize = 13.sp)
    }
    SectionTitle(stringResource(R.string.server))
    if (state == AccountState.SignedOut) {
        OutlinedTextField(
            value = server,
            onValueChange = { server = it },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
    } else {
        Text(model.syncServer())
    }
    Spacer(Modifier.height(6.dp))
    Text(stringResource(R.string.server_detail), color = AtollColors.TextFaint, fontSize = 12.sp)
}

@Composable
private fun SearchSection(model: BrowserModel) {
    var selected by remember { mutableStateOf(model.searchUrl()) }
    SectionTitle(stringResource(R.string.search_engine))
    SearchEngines.forEach { engine ->
        Row(
            Modifier
                .fillMaxWidth()
                .clickable {
                    selected = engine.url
                    model.setSearchUrl(engine.url)
                }
                .padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(selected = selected == engine.url, onClick = null)
            Spacer(Modifier.size(12.dp))
            Text(engine.name)
        }
    }
}

private fun host(server: String): String = server.substringAfter("://")

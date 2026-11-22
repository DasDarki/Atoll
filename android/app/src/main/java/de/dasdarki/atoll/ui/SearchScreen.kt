package de.dasdarki.atoll.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.dasdarki.atoll.R
import de.dasdarki.atoll.browser.displayHost

/** One field over the tabs of every workspace, the private tabs and the archive, like Ctrl+K. */
@Composable
fun SearchScreen(model: BrowserModel) {
    val results by model.searchResults.collectAsState()
    var query by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        model.search("")
        focus.requestFocus()
    }

    Column(Modifier.fillMaxSize().background(AtollColors.Background)) {
        Row(Modifier.fillMaxWidth().background(AtollColors.Chrome).padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { model.show(Screen.Browser) }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back))
            }
            OutlinedTextField(
                value = query,
                onValueChange = {
                    query = it
                    model.search(it)
                },
                placeholder = { Text(stringResource(R.string.quick_search_hint)) },
                singleLine = true,
                modifier = Modifier.weight(1f).padding(end = 8.dp).focusRequester(focus),
            )
        }
        LazyColumn(Modifier.weight(1f)) {
            if (query.isNotBlank() && results.tabs.isEmpty() && results.privateTabs.isEmpty() && results.archived.isEmpty()) {
                item { Text(stringResource(R.string.nothing_found), color = AtollColors.TextFaint, modifier = Modifier.padding(24.dp)) }
            }
            if (results.tabs.isNotEmpty() || results.privateTabs.isNotEmpty()) {
                item { Section(stringResource(R.string.open_tabs)) }
            }
            items(results.privateTabs, key = { "private-${it.id}" }) { tab ->
                Hit(Icons.Filled.VisibilityOff, tab.title ?: tab.url, tab.url) { model.selectTab(tab.id) }
            }
            items(results.tabs, key = { "tab-${it.id}" }) { tab ->
                Hit(Icons.Filled.Public, tab.title ?: tab.url, tab.url) { model.selectTab(tab.id) }
            }
            if (results.archived.isNotEmpty()) item { Section(stringResource(R.string.archive)) }
            items(results.archived, key = { "archived-${it.id}" }) { tab ->
                Hit(Icons.Filled.Archive, tab.title ?: tab.url, tab.url) { model.restoreArchivedTab(tab.id) }
            }
        }
    }
}

@Composable
private fun Section(text: String) {
    Text(
        text.uppercase(),
        color = AtollColors.TextFaint,
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp),
    )
}

@Composable
private fun Hit(icon: ImageVector, title: String, url: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = AtollColors.TextFaint, modifier = Modifier.size(18.dp))
        Spacer(Modifier.size(12.dp))
        Column {
            Text(title.ifBlank { url }, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (url.isNotEmpty()) Text(displayHost(url), color = AtollColors.TextFaint, fontSize = 12.sp, maxLines = 1)
        }
    }
}

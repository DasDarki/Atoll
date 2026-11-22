package de.dasdarki.atoll.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.dasdarki.atoll.R
import de.dasdarki.atoll.browser.displayHost
import de.dasdarki.atoll.data.ArchivedTabEntity

@Composable
fun ArchiveScreen(model: BrowserModel) {
    val archive by model.archive.collectAsState()
    var query by remember { mutableStateOf("") }

    Column(Modifier.fillMaxSize().background(AtollColors.Background)) {
        Row(Modifier.fillMaxWidth().background(AtollColors.Chrome).padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { model.show(Screen.Browser) }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back))
            }
            Text(stringResource(R.string.archive), fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
        }
        OutlinedTextField(
            value = query,
            onValueChange = {
                query = it
                model.setArchiveQuery(it)
            },
            placeholder = { Text(stringResource(R.string.archive_search)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
        )
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 16.dp)) {
            if (archive.isEmpty()) {
                item {
                    Text(
                        stringResource(if (query.isBlank()) R.string.archive_empty else R.string.archive_nothing_found),
                        color = AtollColors.TextFaint,
                        modifier = Modifier.padding(24.dp),
                    )
                }
            }
            archive.forEach { workspace ->
                item(key = "workspace-${workspace.workspace.id}") {
                    Header(
                        title = workspace.workspace.name,
                        large = true,
                        onRestore = { model.restoreArchivedWorkspace(workspace.workspace.id) },
                        onDelete = { model.deleteArchivedWorkspace(workspace.workspace.id) },
                    )
                }
                workspace.islands.forEach { island ->
                    item(key = "island-${island.island.id}") {
                        Header(
                            title = island.island.name,
                            color = island.island.color,
                            count = island.tabs.size,
                            onRestore = { model.restoreArchivedIsland(island.island.id) },
                            onDelete = { model.deleteArchivedIsland(island.island.id) },
                        )
                    }
                    items(island.tabs, key = { "tab-${it.id}" }) { tab -> ArchivedTabRow(tab, model) }
                }
            }
        }
    }
}

@Composable
private fun Header(
    title: String,
    large: Boolean = false,
    color: Int? = null,
    count: Int? = null,
    onRestore: () -> Unit,
    onDelete: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = if (large) 16.dp else 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (color != null) {
            Box(Modifier.size(10.dp).background(islandColor(color), CircleShape))
            Spacer(Modifier.size(10.dp))
        }
        Text(
            if (large) title.uppercase() else title,
            color = if (large) AtollColors.TextFaint else AtollColors.Text,
            fontSize = if (large) 12.sp else 15.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        count?.let { Text(it.toString(), color = AtollColors.TextFaint, fontSize = 12.sp) }
        Box {
            IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, stringResource(R.string.menu)) }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(text = { Text(stringResource(R.string.restore_all)) }, onClick = {
                    menu = false
                    onRestore()
                })
                DropdownMenuItem(text = { Text(stringResource(R.string.delete)) }, onClick = {
                    menu = false
                    onDelete()
                })
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ArchivedTabRow(tab: ArchivedTabEntity, model: BrowserModel) {
    var menu by remember { mutableStateOf(false) }
    Box {
        Column(
            Modifier
                .fillMaxWidth()
                .combinedClickable(onClick = { model.restoreArchivedTab(tab.id) }, onLongClick = { menu = true })
                .padding(start = 36.dp, end = 16.dp, top = 6.dp, bottom = 6.dp),
        ) {
            Text(tab.title?.takeIf { it.isNotBlank() } ?: tab.url, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(displayHost(tab.url), color = AtollColors.TextFaint, fontSize = 12.sp, maxLines = 1)
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            DropdownMenuItem(text = { Text(stringResource(R.string.restore)) }, onClick = {
                menu = false
                model.restoreArchivedTab(tab.id)
            })
            DropdownMenuItem(text = { Text(stringResource(R.string.delete)) }, onClick = {
                menu = false
                model.deleteArchivedTab(tab.id)
            })
        }
    }
}

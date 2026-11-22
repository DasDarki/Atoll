package de.dasdarki.atoll.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.dasdarki.atoll.R
import de.dasdarki.atoll.browser.displayHost
import de.dasdarki.atoll.data.IslandEntity
import de.dasdarki.atoll.data.TabEntity
import de.dasdarki.atoll.data.WorkspaceEntity

/** What a dialog of the overview is about. */
private sealed interface Prompt {
    data object NewWorkspace : Prompt

    data object NewIsland : Prompt

    data class RenameWorkspace(val workspace: WorkspaceEntity) : Prompt

    data class DeleteWorkspace(val workspace: WorkspaceEntity) : Prompt

    data class RenameIsland(val island: IslandEntity) : Prompt

    data class ColorIsland(val island: IslandEntity) : Prompt

    data class CloseIsland(val island: IslandEntity, val tabs: Int) : Prompt

    data class ArchiveIsland(val island: IslandEntity, val tabs: Int) : Prompt
}

@Composable
fun TabsScreen(model: BrowserModel) {
    val workspaces by model.workspaces.collectAsState()
    val workspace by model.workspace.collectAsState()
    val islands by model.islands.collectAsState()
    val activeTab by model.activeTab.collectAsState()
    val privateTabs by model.privateTabs.collectAsState()
    var prompt by remember { mutableStateOf<Prompt?>(null) }

    Column(Modifier.fillMaxSize().background(AtollColors.Background)) {
        WorkspaceRow(
            workspaces = workspaces,
            current = workspace,
            onSelect = model::switchWorkspace,
            onNew = { prompt = Prompt.NewWorkspace },
            onRename = { prompt = Prompt.RenameWorkspace(it) },
            onDelete = { prompt = Prompt.DeleteWorkspace(it) },
        )
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(bottom = 12.dp)) {
            if (privateTabs.isNotEmpty()) {
                item(key = "private") {
                    Row(
                        Modifier.fillMaxWidth().padding(start = 16.dp, top = 14.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Filled.VisibilityOff, null, tint = AtollColors.AccentCyan, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.size(8.dp))
                        Text(stringResource(R.string.private_tabs), fontWeight = FontWeight.SemiBold)
                    }
                }
                items(privateTabs, key = { "private-${it.id}" }) { tab ->
                    PrivateTabRow(tab, tab.id == activeTab, model)
                }
            }
            if (islands.isEmpty()) {
                item {
                    Text(
                        stringResource(R.string.no_tabs),
                        color = AtollColors.TextFaint,
                        modifier = Modifier.padding(24.dp),
                    )
                }
            }
            islands.forEach { group ->
                item(key = "island-${group.island.id}") {
                    IslandHeader(
                        group = group,
                        onToggle = { model.toggleIsland(group.island) },
                        onNewTab = { model.newTabInIsland(group.island.id) },
                        onRename = { prompt = Prompt.RenameIsland(group.island) },
                        onColor = { prompt = Prompt.ColorIsland(group.island) },
                        onClose = { prompt = Prompt.CloseIsland(group.island, group.tabs.size) },
                        onArchive = { prompt = Prompt.ArchiveIsland(group.island, group.tabs.size) },
                    )
                }
                if (!group.island.collapsed) {
                    items(group.tabs, key = { "tab-${it.id}" }) { tab ->
                        TabRow(
                            tab = tab,
                            model = model,
                            active = tab.id == activeTab,
                            islands = islands.map { it.island }.filter { it.id != tab.islandId },
                        )
                    }
                }
            }
        }
        Row(
            Modifier.fillMaxWidth().background(AtollColors.Chrome).padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = { prompt = Prompt.NewIsland }) { Text(stringResource(R.string.new_island)) }
            TextButton(onClick = model::newTab) { Text(stringResource(R.string.new_tab)) }
            TextButton(onClick = { model.show(Screen.Browser) }) { Text(stringResource(R.string.done)) }
        }
    }

    when (val current = prompt) {
        null -> {}
        Prompt.NewWorkspace -> NameDialog(stringResource(R.string.new_workspace), "", { prompt = null }) {
            model.createWorkspace(it)
            prompt = null
        }
        Prompt.NewIsland -> NameDialog(stringResource(R.string.new_island), "", { prompt = null }) {
            model.createIsland(it)
            prompt = null
        }
        is Prompt.RenameWorkspace ->
            NameDialog(stringResource(R.string.rename_workspace), current.workspace.name, { prompt = null }) {
                model.renameWorkspace(current.workspace.id, it)
                prompt = null
            }
        is Prompt.DeleteWorkspace -> ConfirmDialog(
            title = stringResource(R.string.delete_workspace_title),
            message = stringResource(R.string.delete_workspace_message, current.workspace.name),
            confirm = stringResource(R.string.delete),
            onDismiss = { prompt = null },
        ) {
            model.deleteWorkspace(current.workspace.id)
            prompt = null
        }
        is Prompt.RenameIsland ->
            NameDialog(stringResource(R.string.rename_island), current.island.name, { prompt = null }) {
                model.renameIsland(current.island.id, it)
                prompt = null
            }
        is Prompt.ColorIsland -> ColorDialog(current.island.color, { prompt = null }) {
            model.setIslandColor(current.island.id, it)
            prompt = null
        }
        is Prompt.ArchiveIsland -> ConfirmDialog(
            title = stringResource(R.string.archive_island_title),
            message = pluralStringResource(R.plurals.archive_island_message, current.tabs, current.island.name, current.tabs),
            confirm = stringResource(R.string.archive_action),
            onDismiss = { prompt = null },
        ) {
            model.archiveIsland(current.island.id)
            prompt = null
        }
        is Prompt.CloseIsland -> ConfirmDialog(
            title = stringResource(R.string.close_island_title),
            message = pluralStringResource(R.plurals.close_island_message, current.tabs, current.island.name, current.tabs),
            confirm = stringResource(R.string.close),
            onDismiss = { prompt = null },
        ) {
            model.deleteIsland(current.island.id)
            prompt = null
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun WorkspaceRow(
    workspaces: List<WorkspaceEntity>,
    current: Long,
    onSelect: (Long) -> Unit,
    onNew: () -> Unit,
    onRename: (WorkspaceEntity) -> Unit,
    onDelete: (WorkspaceEntity) -> Unit,
) {
    LazyRow(
        Modifier.fillMaxWidth().background(AtollColors.Chrome).padding(vertical = 10.dp),
        contentPadding = PaddingValues(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items(workspaces, key = { it.id }) { workspace ->
            var menu by remember { mutableStateOf(false) }
            val selected = workspace.id == current
            Box {
                Text(
                    workspace.name,
                    color = if (selected) AtollColors.Text else AtollColors.TextMuted,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    modifier = Modifier
                        .background(if (selected) AtollColors.Selected else AtollColors.Surface, RoundedCornerShape(8.dp))
                        .combinedClickable(onClick = { onSelect(workspace.id) }, onLongClick = { menu = true })
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                )
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.rename)) }, onClick = {
                        menu = false
                        onRename(workspace)
                    })
                    if (workspaces.size > 1) {
                        DropdownMenuItem(text = { Text(stringResource(R.string.delete)) }, onClick = {
                            menu = false
                            onDelete(workspace)
                        })
                    }
                }
            }
        }
        item {
            IconButton(onClick = onNew) { Icon(Icons.Filled.Add, stringResource(R.string.new_workspace)) }
        }
    }
}

@Composable
private fun IslandHeader(
    group: IslandGroup,
    onToggle: () -> Unit,
    onNewTab: () -> Unit,
    onRename: () -> Unit,
    onColor: () -> Unit,
    onClose: () -> Unit,
    onArchive: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    Row(
        Modifier
            .fillMaxWidth()
            .combinedClickableCompat(onClick = onToggle, onLongClick = { menu = true })
            .padding(start = 16.dp, end = 4.dp, top = 14.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(10.dp).background(islandColor(group.island.color), CircleShape))
        Spacer(Modifier.size(10.dp))
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            Text(
                group.island.name,
                fontWeight = FontWeight.SemiBold,
                color = AtollColors.Text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            Spacer(Modifier.size(8.dp))
            Text(group.tabs.size.toString(), color = AtollColors.TextFaint, fontSize = 12.sp)
        }
        Icon(
            if (group.island.collapsed) Icons.Filled.ExpandMore else Icons.Filled.ExpandLess,
            contentDescription = null,
            tint = AtollColors.TextFaint,
        )
        Box {
            IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, stringResource(R.string.menu)) }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(text = { Text(stringResource(R.string.new_tab_here)) }, onClick = {
                    menu = false
                    onNewTab()
                })
                DropdownMenuItem(text = { Text(stringResource(R.string.rename)) }, onClick = {
                    menu = false
                    onRename()
                })
                DropdownMenuItem(text = { Text(stringResource(R.string.island_color)) }, onClick = {
                    menu = false
                    onColor()
                })
                DropdownMenuItem(text = { Text(stringResource(R.string.archive_island)) }, onClick = {
                    menu = false
                    onArchive()
                })
                DropdownMenuItem(text = { Text(stringResource(R.string.close_island)) }, onClick = {
                    menu = false
                    onClose()
                })
            }
        }
    }
}

@Composable
private fun TabRow(tab: TabEntity, model: BrowserModel, active: Boolean, islands: List<IslandEntity>) {
    var menu by remember { mutableStateOf(false) }
    var moving by remember { mutableStateOf(false) }
    val icon = model.icons[tab.id]
    Box {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 1.dp)
                .background(if (active) AtollColors.Selected else AtollColors.Background, RoundedCornerShape(8.dp))
                .combinedClickableCompat(onClick = { model.selectTab(tab.id) }, onLongClick = { menu = true })
                .padding(start = 12.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) {
                Image(icon.asImageBitmap(), contentDescription = null, modifier = Modifier.size(18.dp))
            } else {
                Icon(Icons.Filled.Public, contentDescription = null, tint = AtollColors.TextFaint, modifier = Modifier.size(18.dp))
            }
            Spacer(Modifier.size(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    tab.title ?: if (tab.isBlank) stringResource(R.string.new_tab) else displayHost(tab.url),
                    color = AtollColors.Text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!tab.isBlank) {
                    Text(
                        displayHost(tab.url),
                        color = AtollColors.TextFaint,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            IconButton(onClick = { model.closeTab(tab.id) }) {
                Icon(Icons.Filled.Close, stringResource(R.string.close_tab), tint = AtollColors.TextMuted)
            }
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            if (islands.isNotEmpty()) {
                DropdownMenuItem(text = { Text(stringResource(R.string.move_to_island)) }, onClick = {
                    menu = false
                    moving = true
                })
            }
            DropdownMenuItem(text = { Text(stringResource(R.string.archive_tab)) }, onClick = {
                menu = false
                model.archiveTab(tab.id)
            })
            DropdownMenuItem(text = { Text(stringResource(R.string.close_tab)) }, onClick = {
                menu = false
                model.closeTab(tab.id)
            })
        }
        DropdownMenu(expanded = moving, onDismissRequest = { moving = false }) {
            islands.forEach { island ->
                DropdownMenuItem(
                    leadingIcon = { Box(Modifier.size(10.dp).background(islandColor(island.color), CircleShape)) },
                    text = { Text(island.name) },
                    onClick = {
                        moving = false
                        model.moveTab(tab.id, island.id)
                    },
                )
            }
        }
    }
}

@Composable
private fun PrivateTabRow(tab: PrivateTab, active: Boolean, model: BrowserModel) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 1.dp)
            .background(if (active) AtollColors.Selected else AtollColors.Background, RoundedCornerShape(8.dp))
            .combinedClickableCompat(onClick = { model.selectTab(tab.id) }, onLongClick = {})
            .padding(start = 12.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.VisibilityOff, contentDescription = null, tint = AtollColors.AccentCyan, modifier = Modifier.size(18.dp))
        Spacer(Modifier.size(12.dp))
        Text(
            tab.title ?: if (tab.url.isEmpty()) stringResource(R.string.new_private_tab) else displayHost(tab.url),
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        IconButton(onClick = { model.closeTab(tab.id) }) {
            Icon(Icons.Filled.Close, stringResource(R.string.close_tab), tint = AtollColors.TextMuted)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
private fun Modifier.combinedClickableCompat(onClick: () -> Unit, onLongClick: () -> Unit): Modifier =
    combinedClickable(onClick = onClick, onLongClick = onLongClick)

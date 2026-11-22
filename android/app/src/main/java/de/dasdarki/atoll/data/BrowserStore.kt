package de.dasdarki.atoll.data

import androidx.room.withTransaction
import kotlinx.coroutines.flow.Flow

/** Everything the app does with workspaces, islands and tabs. Positions count from 0 per parent. */
class BrowserStore(private val database: AtollDatabase) {
    private val workspaces = database.workspaces()
    private val islands = database.islands()
    private val tabs = database.tabs()

    fun observeWorkspaces(): Flow<List<WorkspaceEntity>> = workspaces.observeAll()

    fun observeIslands(workspace: Long): Flow<List<IslandEntity>> = islands.observeIn(workspace)

    fun observeTabs(workspace: Long): Flow<List<TabEntity>> = tabs.observeIn(workspace)

    suspend fun tab(id: Long): TabEntity? = tabs.byId(id)

    suspend fun allWorkspaces(): List<WorkspaceEntity> = workspaces.all()

    suspend fun island(id: Long): IslandEntity? = islands.byId(id)

    suspend fun tabsIn(workspace: Long): List<TabEntity> = tabs.allIn(workspace)

    suspend fun workspaceOfTab(tab: Long): Long? {
        val record = tabs.byId(tab) ?: return null
        return islands.byId(record.islandId)?.workspaceId
    }

    /** The first workspace, made with [name] when there is none. */
    suspend fun ensureWorkspace(name: String): WorkspaceEntity = database.withTransaction {
        workspaces.all().firstOrNull() ?: WorkspaceEntity(name = name, position = 0).let {
            it.copy(id = workspaces.insert(it))
        }
    }

    suspend fun createWorkspace(name: String): Long = database.withTransaction {
        workspaces.insert(WorkspaceEntity(name = name, position = workspaces.all().size))
    }

    suspend fun renameWorkspace(id: Long, name: String) {
        workspaces.byId(id)?.let { workspaces.update(it.copy(name = name)) }
    }

    /** Removes a workspace with its islands and tabs; the last one always stays. */
    suspend fun deleteWorkspace(id: Long): Boolean = database.withTransaction {
        val all = workspaces.all()
        if (all.size <= 1 || all.none { it.id == id }) return@withTransaction false
        workspaces.delete(id)
        all.filter { it.id != id }.forEachIndexed { index, workspace ->
            if (workspace.position != index) workspaces.update(workspace.copy(position = index))
        }
        true
    }

    suspend fun createIsland(workspace: Long, name: String): Long = database.withTransaction {
        val existing = islands.allIn(workspace)
        islands.insert(
            IslandEntity(
                workspaceId = workspace,
                name = name,
                position = existing.size,
                color = nextColor(existing),
                lastUsedAt = System.currentTimeMillis(),
            ),
        )
    }

    suspend fun renameIsland(id: Long, name: String) {
        islands.byId(id)?.let { islands.update(it.copy(name = name)) }
    }

    suspend fun setIslandColor(id: Long, color: Int) {
        islands.byId(id)?.let { islands.update(it.copy(color = color)) }
    }

    suspend fun setIslandCollapsed(id: Long, collapsed: Boolean) {
        islands.byId(id)?.let { islands.update(it.copy(collapsed = collapsed)) }
    }

    /** Removes an island together with its tabs. */
    suspend fun deleteIsland(id: Long) = database.withTransaction {
        val island = islands.byId(id) ?: return@withTransaction
        islands.delete(id)
        renumberIslands(island.workspaceId)
    }

    /**
     * Opens a tab right after [after], or at the end of the first island of [workspace], which is
     * made with [islandName] when the workspace has none.
     */
    suspend fun newTab(workspace: Long, after: Long?, url: String, islandName: String): Long =
        database.withTransaction {
            val anchor = after?.let { tabs.byId(it) }
            val islandId = anchor?.islandId
                ?: islands.allIn(workspace).firstOrNull()?.id
                ?: createIsland(workspace, islandName)
            val siblings = tabs.allInIsland(islandId)
            val index = anchor?.let { found -> siblings.indexOfFirst { it.id == found.id } + 1 }
                ?: siblings.size
            val now = System.currentTimeMillis()
            val id = tabs.insert(
                TabEntity(islandId = islandId, url = url, position = index, lastUsedAt = now, createdAt = now),
            )
            val shifted = siblings.drop(index).map { it.copy(position = it.position + 1) }
            if (shifted.isNotEmpty()) tabs.updateAll(shifted)
            touchIsland(islandId, now)
            id
        }

    /** Opens a tab at the end of [island]. */
    suspend fun newTabAtEnd(island: Long, url: String): Long = database.withTransaction {
        val now = System.currentTimeMillis()
        val id = tabs.insert(
            TabEntity(islandId = island, url = url, position = tabs.allInIsland(island).size, lastUsedAt = now, createdAt = now),
        )
        touchIsland(island, now)
        id
    }

    suspend fun closeTab(id: Long) = database.withTransaction {
        val tab = tabs.byId(id) ?: return@withTransaction
        tabs.delete(id)
        renumberTabs(tab.islandId)
    }

    /** Puts a tab at the end of another island. */
    suspend fun moveTab(id: Long, island: Long) = database.withTransaction {
        val tab = tabs.byId(id) ?: return@withTransaction
        if (tab.islandId == island) return@withTransaction
        tabs.update(tab.copy(islandId = island, position = tabs.allInIsland(island).size))
        renumberTabs(tab.islandId)
    }

    suspend fun setPage(id: Long, url: String, title: String?) = tabs.setPage(id, url, title)

    /** Notes that a tab was just looked at. */
    suspend fun touchTab(id: Long) = database.withTransaction {
        val tab = tabs.byId(id) ?: return@withTransaction
        val now = System.currentTimeMillis()
        tabs.touch(id, now)
        touchIsland(tab.islandId, now)
    }

    private suspend fun touchIsland(id: Long, at: Long) {
        islands.byId(id)?.let { islands.update(it.copy(lastUsedAt = at)) }
    }

    private suspend fun renumberTabs(island: Long) {
        val changed = tabs.allInIsland(island)
            .mapIndexedNotNull { index, tab -> tab.takeIf { it.position != index }?.copy(position = index) }
        if (changed.isNotEmpty()) tabs.updateAll(changed)
    }

    private suspend fun renumberIslands(workspace: Long) {
        val changed = islands.allIn(workspace)
            .mapIndexedNotNull { index, island -> island.takeIf { it.position != index }?.copy(position = index) }
        if (changed.isNotEmpty()) islands.updateAll(changed)
    }

    /** The colour for the next island, by count like on the desktop. */
    private fun nextColor(existing: List<IslandEntity>): Int = existing.size % ISLAND_COLOR_COUNT

    companion object {
        const val ISLAND_COLOR_COUNT = 8
    }
}

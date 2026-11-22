package de.dasdarki.atoll.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface ArchiveDao {
    @Query("SELECT * FROM archived_workspace ORDER BY position, id")
    fun observeWorkspaces(): Flow<List<ArchivedWorkspaceEntity>>

    @Query("SELECT * FROM archived_island ORDER BY position, id")
    fun observeIslands(): Flow<List<ArchivedIslandEntity>>

    @Query("SELECT * FROM archived_tab ORDER BY archived_island_id, id DESC")
    fun observeTabs(): Flow<List<ArchivedTabEntity>>

    @Query("SELECT * FROM archived_workspace WHERE workspace_id = :workspace")
    suspend fun workspaceCopyOf(workspace: Long): ArchivedWorkspaceEntity?

    @Query("SELECT * FROM archived_island WHERE island_id = :island")
    suspend fun islandCopyOf(island: Long): ArchivedIslandEntity?

    @Query("SELECT * FROM archived_workspace WHERE id = :id")
    suspend fun workspace(id: Long): ArchivedWorkspaceEntity?

    @Query("SELECT * FROM archived_island WHERE id = :id")
    suspend fun island(id: Long): ArchivedIslandEntity?

    @Query("SELECT * FROM archived_tab WHERE id = :id")
    suspend fun tab(id: Long): ArchivedTabEntity?

    @Query("SELECT id FROM archived_tab WHERE archived_island_id = :island ORDER BY id DESC")
    suspend fun tabsOfIsland(island: Long): List<Long>

    @Query(
        "SELECT archived_island.id FROM archived_island " +
            "JOIN archived_tab ON archived_tab.archived_island_id = archived_island.id " +
            "WHERE archived_island.archived_workspace_id = :workspace " +
            "GROUP BY archived_island.id ORDER BY MAX(archived_tab.id) DESC",
    )
    suspend fun islandsOfWorkspace(workspace: Long): List<Long>

    @Query("SELECT * FROM archived_tab WHERE url LIKE :pattern OR title LIKE :pattern ORDER BY archived_at DESC LIMIT :limit")
    suspend fun search(pattern: String, limit: Int): List<ArchivedTabEntity>

    @Insert
    suspend fun insertWorkspace(workspace: ArchivedWorkspaceEntity): Long

    @Insert
    suspend fun insertIsland(island: ArchivedIslandEntity): Long

    @Insert
    suspend fun insertTab(tab: ArchivedTabEntity): Long

    @Update
    suspend fun updateWorkspace(workspace: ArchivedWorkspaceEntity)

    @Update
    suspend fun updateIsland(island: ArchivedIslandEntity)

    @Query("DELETE FROM archived_tab WHERE id = :id")
    suspend fun deleteTab(id: Long)

    @Query("DELETE FROM archived_island WHERE id = :id")
    suspend fun deleteIsland(id: Long)

    @Query("DELETE FROM archived_workspace WHERE id = :id")
    suspend fun deleteWorkspace(id: Long)

    @Query("DELETE FROM archived_island WHERE id NOT IN (SELECT archived_island_id FROM archived_tab)")
    suspend fun forgetEmptyIslands()

    @Query("DELETE FROM archived_workspace WHERE id NOT IN (SELECT archived_workspace_id FROM archived_island)")
    suspend fun forgetEmptyWorkspaces()
}

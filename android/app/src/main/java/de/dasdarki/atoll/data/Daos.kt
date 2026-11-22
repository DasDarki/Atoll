package de.dasdarki.atoll.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface WorkspaceDao {
    @Query("SELECT * FROM workspace ORDER BY position")
    fun observeAll(): Flow<List<WorkspaceEntity>>

    @Query("SELECT * FROM workspace ORDER BY position")
    suspend fun all(): List<WorkspaceEntity>

    @Query("SELECT * FROM workspace WHERE id = :id")
    suspend fun byId(id: Long): WorkspaceEntity?

    @Insert
    suspend fun insert(workspace: WorkspaceEntity): Long

    @Update
    suspend fun update(workspace: WorkspaceEntity)

    @Query("DELETE FROM workspace WHERE id = :id")
    suspend fun delete(id: Long)
}

@Dao
interface IslandDao {
    @Query("SELECT * FROM island WHERE workspace_id = :workspace ORDER BY position")
    fun observeIn(workspace: Long): Flow<List<IslandEntity>>

    @Query("SELECT * FROM island WHERE workspace_id = :workspace ORDER BY position")
    suspend fun allIn(workspace: Long): List<IslandEntity>

    @Query("SELECT * FROM island WHERE id = :id")
    suspend fun byId(id: Long): IslandEntity?

    @Insert
    suspend fun insert(island: IslandEntity): Long

    @Update
    suspend fun update(island: IslandEntity)

    @Update
    suspend fun updateAll(islands: List<IslandEntity>)

    @Query("DELETE FROM island WHERE id = :id")
    suspend fun delete(id: Long)
}

@Dao
interface TabDao {
    @Query(
        "SELECT tab.* FROM tab JOIN island ON island.id = tab.island_id " +
            "WHERE island.workspace_id = :workspace ORDER BY island.position, tab.position",
    )
    fun observeIn(workspace: Long): Flow<List<TabEntity>>

    @Query(
        "SELECT tab.* FROM tab JOIN island ON island.id = tab.island_id " +
            "WHERE island.workspace_id = :workspace ORDER BY island.position, tab.position",
    )
    suspend fun allIn(workspace: Long): List<TabEntity>

    @Query("SELECT * FROM tab WHERE island_id = :island ORDER BY position")
    suspend fun allInIsland(island: Long): List<TabEntity>

    @Query("SELECT * FROM tab WHERE id = :id")
    suspend fun byId(id: Long): TabEntity?

    @Insert
    suspend fun insert(tab: TabEntity): Long

    @Update
    suspend fun update(tab: TabEntity)

    @Update
    suspend fun updateAll(tabs: List<TabEntity>)

    @Query("UPDATE tab SET url = :url, title = :title WHERE id = :id")
    suspend fun setPage(id: Long, url: String, title: String?)

    @Query("UPDATE tab SET last_used_at = :at WHERE id = :id")
    suspend fun touch(id: Long, at: Long)

    @Query("DELETE FROM tab WHERE id = :id")
    suspend fun delete(id: Long)

    @Query(
        "SELECT * FROM tab WHERE url LIKE :pattern OR title LIKE :pattern " +
            "ORDER BY last_used_at IS NULL, last_used_at DESC LIMIT :limit",
    )
    suspend fun search(pattern: String, limit: Int): List<TabEntity>
}

package de.dasdarki.atoll.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import java.util.UUID

/** A fresh id for a record that is kept in step between devices. */
fun newSyncId(): String = UUID.randomUUID().toString()

@Entity(tableName = "workspace", indices = [Index(value = ["sync_id"], unique = true)])
data class WorkspaceEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "sync_id") val syncId: String = newSyncId(),
    val name: String,
    val position: Int,
    @ColumnInfo(name = "sync_order") val syncOrder: String? = null,
)

@Entity(
    tableName = "island",
    foreignKeys = [
        ForeignKey(
            entity = WorkspaceEntity::class,
            parentColumns = ["id"],
            childColumns = ["workspace_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["sync_id"], unique = true), Index(value = ["workspace_id", "position"])],
)
data class IslandEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "sync_id") val syncId: String = newSyncId(),
    @ColumnInfo(name = "workspace_id") val workspaceId: Long,
    val name: String,
    val position: Int,
    val collapsed: Boolean = false,
    /** An index into [de.dasdarki.atoll.ui.IslandColors], the same palette as on the desktop. */
    val color: Int = 0,
    @ColumnInfo(name = "last_used_at") val lastUsedAt: Long? = null,
    @ColumnInfo(name = "sync_order") val syncOrder: String? = null,
)

@Entity(
    tableName = "tab",
    foreignKeys = [
        ForeignKey(
            entity = IslandEntity::class,
            parentColumns = ["id"],
            childColumns = ["island_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["sync_id"], unique = true), Index(value = ["island_id", "position"])],
)
data class TabEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "sync_id") val syncId: String = newSyncId(),
    @ColumnInfo(name = "island_id") val islandId: Long,
    /** Empty for a tab that shows the start page. */
    val url: String,
    val title: String? = null,
    val position: Int,
    val pinned: Boolean = false,
    @ColumnInfo(name = "last_used_at") val lastUsedAt: Long? = null,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "sync_order") val syncOrder: String? = null,
) {
    val isBlank: Boolean get() = url.isEmpty()
}

@Entity(tableName = "archived_workspace", indices = [Index(value = ["sync_id"], unique = true), Index(value = ["workspace_id"], unique = true)])
data class ArchivedWorkspaceEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "sync_id") val syncId: String = newSyncId(),
    /** The workspace this copy stands for while it still exists. */
    @ColumnInfo(name = "workspace_id") val workspaceId: Long?,
    val name: String,
    val position: Int,
)

@Entity(
    tableName = "archived_island",
    foreignKeys = [
        ForeignKey(
            entity = ArchivedWorkspaceEntity::class,
            parentColumns = ["id"],
            childColumns = ["archived_workspace_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index(value = ["sync_id"], unique = true),
        Index(value = ["island_id"], unique = true),
        Index(value = ["archived_workspace_id", "position"]),
    ],
)
data class ArchivedIslandEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "sync_id") val syncId: String = newSyncId(),
    @ColumnInfo(name = "archived_workspace_id") val archivedWorkspaceId: Long,
    /** The island this copy stands for while it still exists. */
    @ColumnInfo(name = "island_id") val islandId: Long?,
    val name: String,
    val color: Int = 0,
    val position: Int,
)

@Entity(
    tableName = "archived_tab",
    foreignKeys = [
        ForeignKey(
            entity = ArchivedIslandEntity::class,
            parentColumns = ["id"],
            childColumns = ["archived_island_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["sync_id"], unique = true), Index(value = ["archived_island_id", "position"])],
)
data class ArchivedTabEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "sync_id") val syncId: String = newSyncId(),
    @ColumnInfo(name = "archived_island_id") val archivedIslandId: Long,
    val url: String,
    val title: String? = null,
    /** The place the tab had in its island when it left. */
    val position: Int,
    val pinned: Boolean = false,
    @ColumnInfo(name = "last_used_at") val lastUsedAt: Long? = null,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "archived_at") val archivedAt: Long,
    /** Whether the tab went to the archive on its own rather than by hand. */
    val unused: Boolean = false,
)

/** A record changed here that the server has not been told about yet, filled by triggers. */
@Entity(tableName = "sync_outbox", primaryKeys = ["kind", "sync_id"])
data class OutboxEntity(
    val kind: String,
    @ColumnInfo(name = "sync_id") val syncId: String,
    val removed: Boolean,
    @ColumnInfo(name = "changed_at") val changedAt: Long,
)

/**
 * One row; `applying` silences the triggers while changes from the server are written. The cursor
 * and the account this device is linked to live here too, so they change with the data.
 */
@Entity(tableName = "sync_control")
data class SyncControlEntity(
    @PrimaryKey val id: Int = 1,
    val applying: Boolean = false,
    val cursor: Long = 0,
    val linked: String? = null,
)

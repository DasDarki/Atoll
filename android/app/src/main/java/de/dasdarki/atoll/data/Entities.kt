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

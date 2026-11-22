package de.dasdarki.atoll.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [WorkspaceEntity::class, IslandEntity::class, TabEntity::class],
    version = 1,
    exportSchema = true,
)
abstract class AtollDatabase : RoomDatabase() {
    abstract fun workspaces(): WorkspaceDao

    abstract fun islands(): IslandDao

    abstract fun tabs(): TabDao

    companion object {
        fun open(context: Context): AtollDatabase =
            Room.databaseBuilder(context, AtollDatabase::class.java, "atoll.db").build()
    }
}

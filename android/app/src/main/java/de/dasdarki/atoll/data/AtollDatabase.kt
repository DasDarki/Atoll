package de.dasdarki.atoll.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        WorkspaceEntity::class,
        IslandEntity::class,
        TabEntity::class,
        ArchivedWorkspaceEntity::class,
        ArchivedIslandEntity::class,
        ArchivedTabEntity::class,
        OutboxEntity::class,
        SyncControlEntity::class,
    ],
    version = 3,
    exportSchema = true,
)
abstract class AtollDatabase : RoomDatabase() {
    abstract fun workspaces(): WorkspaceDao

    abstract fun islands(): IslandDao

    abstract fun tabs(): TabDao

    abstract fun archive(): ArchiveDao

    companion object {
        fun open(context: Context): AtollDatabase =
            Room.databaseBuilder(context, AtollDatabase::class.java, "atoll.db")
                .addMigrations(SyncMigration, TriggerMigration)
                .addCallback(
                    object : Callback() {
                        override fun onCreate(db: SupportSQLiteDatabase) = SyncSchema.create(db)
                    },
                )
                .build()

        /** Replaces the outbox triggers of version 2, which a write of Room could abort. */
        private val TriggerMigration = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) = SyncSchema.create(db)
        }

        /** Adds the archive, the outbox and its triggers to a database of the first version. */
        private val SyncMigration = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                MIGRATION_TABLES.forEach(db::execSQL)
                SyncSchema.create(db)
            }
        }
    }
}

/** The tables of version 2 that version 1 lacks, as Room expects them (see `schemas/2.json`). */
private val MIGRATION_TABLES = listOf(
    "CREATE TABLE IF NOT EXISTS `archived_workspace` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `sync_id` TEXT NOT NULL, `workspace_id` INTEGER, `name` TEXT NOT NULL, `position` INTEGER NOT NULL)",
    "CREATE UNIQUE INDEX IF NOT EXISTS `index_archived_workspace_sync_id` ON `archived_workspace` (`sync_id`)",
    "CREATE UNIQUE INDEX IF NOT EXISTS `index_archived_workspace_workspace_id` ON `archived_workspace` (`workspace_id`)",
    "CREATE TABLE IF NOT EXISTS `archived_island` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `sync_id` TEXT NOT NULL, `archived_workspace_id` INTEGER NOT NULL, `island_id` INTEGER, `name` TEXT NOT NULL, `color` INTEGER NOT NULL, `position` INTEGER NOT NULL, FOREIGN KEY(`archived_workspace_id`) REFERENCES `archived_workspace`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
    "CREATE UNIQUE INDEX IF NOT EXISTS `index_archived_island_sync_id` ON `archived_island` (`sync_id`)",
    "CREATE UNIQUE INDEX IF NOT EXISTS `index_archived_island_island_id` ON `archived_island` (`island_id`)",
    "CREATE INDEX IF NOT EXISTS `index_archived_island_archived_workspace_id_position` ON `archived_island` (`archived_workspace_id`, `position`)",
    "CREATE TABLE IF NOT EXISTS `archived_tab` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `sync_id` TEXT NOT NULL, `archived_island_id` INTEGER NOT NULL, `url` TEXT NOT NULL, `title` TEXT, `position` INTEGER NOT NULL, `pinned` INTEGER NOT NULL, `last_used_at` INTEGER, `created_at` INTEGER NOT NULL, `archived_at` INTEGER NOT NULL, `unused` INTEGER NOT NULL, FOREIGN KEY(`archived_island_id`) REFERENCES `archived_island`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
    "CREATE UNIQUE INDEX IF NOT EXISTS `index_archived_tab_sync_id` ON `archived_tab` (`sync_id`)",
    "CREATE INDEX IF NOT EXISTS `index_archived_tab_archived_island_id_position` ON `archived_tab` (`archived_island_id`, `position`)",
    "CREATE TABLE IF NOT EXISTS `sync_outbox` (`kind` TEXT NOT NULL, `sync_id` TEXT NOT NULL, `removed` INTEGER NOT NULL, `changed_at` INTEGER NOT NULL, PRIMARY KEY(`kind`, `sync_id`))",
    "CREATE TABLE IF NOT EXISTS `sync_control` (`id` INTEGER NOT NULL, `applying` INTEGER NOT NULL, `cursor` INTEGER NOT NULL, `linked` TEXT, PRIMARY KEY(`id`))",
)

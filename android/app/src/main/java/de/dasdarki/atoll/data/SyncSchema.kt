package de.dasdarki.atoll.data

import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * The triggers that fill the outbox, the same as migration 15 of the desktop: every change made
 * here, from wherever it comes, is noted, except while changes from the server are written.
 */
object SyncSchema {
    private class Watched(val table: String, val columns: List<String>)

    private val watched = listOf(
        Watched("workspace", listOf("name", "position")),
        Watched("island", listOf("workspace_id", "name", "position", "collapsed", "color", "last_used_at")),
        Watched("tab", listOf("island_id", "url", "title", "position", "pinned", "last_used_at")),
        Watched("archived_workspace", listOf("workspace_id", "name", "position")),
        Watched("archived_island", listOf("archived_workspace_id", "island_id", "name", "color", "position")),
        Watched(
            "archived_tab",
            listOf("archived_island_id", "url", "title", "position", "pinned", "last_used_at", "created_at", "archived_at", "unused"),
        ),
    )

    private const val NOW = "CAST((julianday('now') - 2440587.5) * 86400000 AS INTEGER)"
    private const val QUIET = "(SELECT applying FROM sync_control) = 0"

    fun create(database: SupportSQLiteDatabase) {
        database.execSQL("INSERT OR IGNORE INTO sync_control (id, applying, cursor) VALUES (1, 0, 0)")
        for (table in watched) {
            val name = table.table
            val changed = table.columns.joinToString(" OR ") { "OLD.$it IS NOT NEW.$it" }
            database.execSQL(
                """CREATE TRIGGER IF NOT EXISTS ${name}_sync_insert AFTER INSERT ON $name
                BEGIN
                    INSERT OR REPLACE INTO sync_outbox (kind, sync_id, removed, changed_at)
                    SELECT '$name', sync_id, 0, $NOW FROM $name WHERE id = NEW.id AND $QUIET;
                END""",
            )
            database.execSQL(
                """CREATE TRIGGER IF NOT EXISTS ${name}_sync_update AFTER UPDATE OF ${table.columns.joinToString()} ON $name
                WHEN $changed
                BEGIN
                    INSERT OR REPLACE INTO sync_outbox (kind, sync_id, removed, changed_at)
                    SELECT '$name', NEW.sync_id, 0, $NOW WHERE $QUIET;
                END""",
            )
            database.execSQL(
                """CREATE TRIGGER IF NOT EXISTS ${name}_sync_delete AFTER DELETE ON $name
                BEGIN
                    INSERT OR REPLACE INTO sync_outbox (kind, sync_id, removed, changed_at)
                    SELECT '$name', OLD.sync_id, 1, $NOW WHERE $QUIET;
                END""",
            )
        }
        database.execSQL(
            """CREATE TRIGGER IF NOT EXISTS island_gone_from_archive AFTER DELETE ON island
            BEGIN
                UPDATE archived_island SET island_id = NULL WHERE island_id = OLD.id;
            END""",
        )
        database.execSQL(
            """CREATE TRIGGER IF NOT EXISTS workspace_gone_from_archive AFTER DELETE ON workspace
            BEGIN
                UPDATE archived_workspace SET workspace_id = NULL WHERE workspace_id = OLD.id;
            END""",
        )
    }
}

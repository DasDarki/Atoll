package de.dasdarki.atoll.data

import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * The triggers that fill the outbox, the same as migration 15 of the desktop: every change made
 * here, from wherever it comes, is noted, except while changes from the server are written. They
 * delete an older entry before inserting instead of `INSERT OR REPLACE`: Room writes with
 * `OR ABORT`, and SQLite lets that override the conflict policy inside a trigger.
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

    /** Creates the control row and every trigger, replacing triggers of an earlier version. */
    fun create(database: SupportSQLiteDatabase) {
        database.execSQL("INSERT OR IGNORE INTO sync_control (id, applying, cursor) VALUES (1, 0, 0)")
        for (table in watched) {
            val name = table.table
            val changed = table.columns.joinToString(" OR ") { "OLD.$it IS NOT NEW.$it" }
            listOf("insert", "update", "delete").forEach { database.execSQL("DROP TRIGGER IF EXISTS ${name}_sync_$it") }
            database.execSQL(note(name, "insert", "AFTER INSERT ON $name WHEN $QUIET", "NEW", removed = false))
            database.execSQL(
                note(name, "update", "AFTER UPDATE OF ${table.columns.joinToString()} ON $name WHEN ($changed) AND $QUIET", "NEW", removed = false),
            )
            database.execSQL(note(name, "delete", "AFTER DELETE ON $name WHEN $QUIET", "OLD", removed = true))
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

    private fun note(table: String, event: String, condition: String, row: String, removed: Boolean) =
        """CREATE TRIGGER ${table}_sync_$event $condition
        BEGIN
            DELETE FROM sync_outbox WHERE kind = '$table' AND sync_id = $row.sync_id;
            INSERT INTO sync_outbox (kind, sync_id, removed, changed_at) VALUES ('$table', $row.sync_id, ${if (removed) 1 else 0}, $NOW);
        END"""
}

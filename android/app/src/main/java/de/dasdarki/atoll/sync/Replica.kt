package de.dasdarki.atoll.sync

import android.content.ContentValues
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import androidx.sqlite.db.SupportSQLiteDatabase

/** A record as it comes from the server: written anew, or removed when [record] is `null`. */
data class Incoming(val kind: Kind, val id: String, val record: Record?)

/** What taking records over changed, for the screens to follow. */
class Applied {
    var changed = 0
    var orphans = 0

    /** Tabs whose address changed, so a loaded page can follow. */
    val movedTabs = mutableListOf<Long>()
    val removedWorkspaces = mutableListOf<Long>()

    fun add(other: Applied) {
        changed += other.changed
        orphans += other.orphans
        movedTabs += other.movedTabs
        removedWorkspaces += other.removedWorkspaces
    }
}

/** An entry of the outbox, as the triggers wrote it. */
data class OutboxEntry(val kind: String, val syncId: String, val removed: Boolean, val changedAt: Long)

/**
 * The local side of sync on the tables Room keeps: reading records for the server and writing
 * what came from it, the same rules as `ReplicaStore` on the desktop. Every call expects to run
 * inside a transaction of [db].
 */
class Replica(private val db: SupportSQLiteDatabase) {
    private sealed interface Container {
        data object Workspaces : Container

        data class Islands(val workspace: Long) : Container

        data class Tabs(val island: Long) : Container
    }

    fun outbox(): List<OutboxEntry> =
        rows("SELECT kind, sync_id, removed, changed_at FROM sync_outbox ORDER BY changed_at, kind, sync_id") {
            OutboxEntry(it.getString(0), it.getString(1), it.getInt(2) != 0, it.getLong(3))
        }

    fun forget(entries: List<OutboxEntry>) {
        entries.forEach {
            db.execSQL(
                "DELETE FROM sync_outbox WHERE kind = ? AND sync_id = ? AND changed_at = ? AND removed = ?",
                arrayOf<Any>(it.kind, it.syncId, it.changedAt, if (it.removed) 1 else 0),
            )
        }
    }

    fun clearOutbox() = db.execSQL("DELETE FROM sync_outbox")

    /** The cursor of the changes taken over and the account this device is linked to. */
    fun controlRow(): Pair<Long, String?> =
        rows("SELECT cursor, linked FROM sync_control WHERE id = 1") { it.getLong(0) to it.getStringOrNull(1) }
            .firstOrNull() ?: (0L to null)

    fun setControl(cursor: Long?, linked: String?) {
        cursor?.let { db.execSQL("UPDATE sync_control SET cursor = ? WHERE id = 1", arrayOf<Any>(it)) }
        linked?.let { db.execSQL("UPDATE sync_control SET linked = ? WHERE id = 1", arrayOf<Any>(it)) }
    }

    /** Forgets which account this device joined, so the next meeting asks again. */
    fun unlink() = db.execSQL("UPDATE sync_control SET linked = NULL, cursor = 0 WHERE id = 1")

    fun record(kind: Kind, id: String): Record? = localId(kind, id)?.let { recordOf(kind, it) }

    /** Every record here, parents first. */
    fun records(): List<Triple<Kind, String, Record>> = Kind.entries.flatMap { kind ->
        rows("SELECT id, sync_id FROM ${kind.table} ORDER BY id") { it.getLong(0) to it.getString(1) }
            .mapNotNull { (local, id) -> recordOf(kind, local)?.let { Triple(kind, id, it) } }
    }

    /** Gives every workspace, island and tab an order key matching its place; returns the changed. */
    fun giveOrderKeys(): List<Pair<Kind, String>> {
        val changed = mutableListOf<Pair<Kind, String>>()
        changed += fixKeys(Kind.Workspace, "SELECT id, sync_id, sync_order FROM workspace ORDER BY position, id")
        for (workspace in ids("SELECT id FROM workspace")) {
            changed += fixKeys(
                Kind.Island,
                "SELECT id, sync_id, sync_order FROM island WHERE workspace_id = ? ORDER BY position, id",
                workspace,
            )
        }
        for (island in ids("SELECT id FROM island")) {
            changed += fixKeys(Kind.Tab, "SELECT id, sync_id, sync_order FROM tab WHERE island_id = ? ORDER BY position, id", island)
        }
        return changed
    }

    fun apply(incoming: List<Incoming>): Applied {
        setApplying(true)
        try {
            return applyQuietly(incoming)
        } finally {
            setApplying(false)
        }
    }

    /** Makes this device hold exactly [records]: what is missing comes, what is not there goes. */
    fun mirror(records: List<Triple<Kind, String, Record>>): Applied {
        val wanted = records.map { it.first to it.second }.toHashSet()
        val incoming = mutableListOf<Incoming>()
        for (kind in Kind.entries) {
            rows("SELECT sync_id FROM ${kind.table}") { it.getString(0) }
                .filter { (kind to it) !in wanted }
                .forEach { incoming += Incoming(kind, it, null) }
        }
        records.forEach { (kind, id, record) -> incoming += Incoming(kind, id, record) }
        return apply(incoming)
    }

    /** Lets a local workspace become the one of the server with the same name, when merging. */
    fun adoptWorkspace(local: Long, id: String) {
        setApplying(true)
        try {
            db.execSQL("UPDATE workspace SET sync_id = ? WHERE id = ?", arrayOf<Any>(id, local))
        } finally {
            setApplying(false)
        }
    }

    fun localId(kind: Kind, id: String): Long? =
        rows("SELECT id FROM ${kind.table} WHERE sync_id = ?", id) { it.getLong(0) }.firstOrNull()

    fun workspaces(): List<Pair<Long, String>> =
        rows("SELECT id, name FROM workspace ORDER BY position, id") { it.getLong(0) to it.getString(1) }

    fun syncIdOfWorkspace(local: Long): String? =
        rows("SELECT sync_id FROM workspace WHERE id = ?", local) { it.getString(0) }.firstOrNull()

    private fun setApplying(applying: Boolean) =
        db.execSQL("UPDATE sync_control SET applying = ? WHERE id = 1", arrayOf<Any>(if (applying) 1 else 0))

    private fun applyQuietly(incoming: List<Incoming>): Applied {
        val applied = Applied()
        val touched = LinkedHashSet<Container>()
        val (removals, writes) = incoming.partition { it.record == null }
        for (removal in removals.sortedByDescending { it.kind.ordinal }) {
            if (remove(removal.kind, removal.id, applied, touched)) applied.changed++
        }
        var waiting = writes.sortedBy { it.kind.ordinal }
        while (true) {
            val before = waiting.size
            waiting = waiting.filter { write ->
                val done = write(write, applied, touched)
                if (done) applied.changed++
                !done
            }
            if (waiting.isEmpty() || waiting.size == before) break
        }
        for (orphan in waiting) {
            if (placeOrphan(orphan, applied, touched)) {
                applied.changed++
                applied.orphans++
            }
        }
        touched.forEach(::sortContainer)
        return applied
    }

    private fun remove(kind: Kind, id: String, applied: Applied, touched: MutableSet<Container>): Boolean {
        val local = localId(kind, id) ?: return false
        when (kind) {
            Kind.Workspace -> {
                applied.removedWorkspaces += local
                touched += Container.Workspaces
            }
            Kind.Island -> long("SELECT workspace_id FROM island WHERE id = ?", local)?.let { touched += Container.Islands(it) }
            Kind.Tab -> long("SELECT island_id FROM tab WHERE id = ?", local)?.let { touched += Container.Tabs(it) }
            else -> {}
        }
        db.execSQL("DELETE FROM ${kind.table} WHERE id = ?", arrayOf<Any>(local))
        return true
    }

    private fun write(change: Incoming, applied: Applied, touched: MutableSet<Container>): Boolean {
        val record = change.record ?: return false
        val existing = localId(change.kind, change.id)
        when (record) {
            is Record.Workspace -> {
                if (existing != null) {
                    update("workspace", existing, "name" to record.name, "sync_order" to record.order)
                } else {
                    db.execSQL(
                        "INSERT INTO workspace (name, position, sync_id, sync_order) " +
                            "VALUES (?, (SELECT COALESCE(MAX(position) + 1, 0) FROM workspace), ?, ?)",
                        arrayOf<Any>(record.name, change.id, record.order),
                    )
                }
                touched += Container.Workspaces
            }
            is Record.Island -> {
                val workspace = localId(Kind.Workspace, record.workspace) ?: return false
                val values = arrayOf<Pair<String, Any?>>(
                    "workspace_id" to workspace, "name" to record.name, "color" to record.color,
                    "collapsed" to record.collapsed, "sync_order" to record.order, "last_used_at" to record.lastUsedAt,
                )
                if (existing != null) {
                    long("SELECT workspace_id FROM island WHERE id = ?", existing)?.let { touched += Container.Islands(it) }
                    update("island", existing, *values)
                } else {
                    insertAtEnd("island", "workspace_id", workspace, change.id, *values)
                }
                touched += Container.Islands(workspace)
            }
            is Record.Tab -> {
                val island = localId(Kind.Island, record.island) ?: return false
                val values = arrayOf<Pair<String, Any?>>(
                    "island_id" to island, "url" to record.url, "title" to record.title, "pinned" to record.pinned,
                    "sync_order" to record.order, "last_used_at" to record.lastUsedAt, "created_at" to record.createdAt,
                )
                if (existing != null) {
                    val before = rows("SELECT island_id, url FROM tab WHERE id = ?", existing) { it.getLong(0) to it.getString(1) }.first()
                    touched += Container.Tabs(before.first)
                    if (before.second != record.url) applied.movedTabs += existing
                    update("tab", existing, *values)
                } else {
                    insertAtEnd("tab", "island_id", island, change.id, *values)
                }
                touched += Container.Tabs(island)
            }
            is Record.ArchivedWorkspace -> {
                val workspace = record.workspace?.let { localId(Kind.Workspace, it) }
                    ?.takeUnless { taken("archived_workspace", "workspace_id", it, change.id) }
                val values = arrayOf<Pair<String, Any?>>("workspace_id" to workspace, "name" to record.name, "position" to record.position)
                if (existing != null) update("archived_workspace", existing, *values) else insert("archived_workspace", change.id, *values)
            }
            is Record.ArchivedIsland -> {
                val owner = localId(Kind.ArchivedWorkspace, record.archivedWorkspace) ?: return false
                val island = record.island?.let { localId(Kind.Island, it) }
                    ?.takeUnless { taken("archived_island", "island_id", it, change.id) }
                val values = arrayOf<Pair<String, Any?>>(
                    "archived_workspace_id" to owner, "island_id" to island, "name" to record.name,
                    "color" to record.color, "position" to record.position,
                )
                if (existing != null) update("archived_island", existing, *values) else insert("archived_island", change.id, *values)
            }
            is Record.ArchivedTab -> {
                val owner = localId(Kind.ArchivedIsland, record.archivedIsland) ?: return false
                val values = arrayOf<Pair<String, Any?>>(
                    "archived_island_id" to owner, "url" to record.url, "title" to record.title, "pinned" to record.pinned,
                    "position" to record.position, "last_used_at" to record.lastUsedAt, "created_at" to record.createdAt,
                    "archived_at" to record.archivedAt, "unused" to record.unused,
                )
                if (existing != null) update("archived_tab", existing, *values) else insert("archived_tab", change.id, *values)
            }
        }
        return true
    }

    /** Puts a record whose parent never arrived somewhere sensible: the first workspace or island. */
    private fun placeOrphan(change: Incoming, applied: Applied, touched: MutableSet<Container>): Boolean {
        val workspace = { ->
            long("SELECT id FROM workspace ORDER BY position, id LIMIT 1")
                ?: insert("workspace", de.dasdarki.atoll.data.newSyncId(), "name" to "Allgemein", "position" to 0)
        }
        val moved = when (val record = change.record) {
            is Record.Island -> {
                val target = syncIdOfWorkspace(workspace()) ?: return false
                record.copy(workspace = target)
            }
            is Record.Tab -> {
                val inWorkspace = workspace()
                val island = long("SELECT id FROM island WHERE workspace_id = ? ORDER BY position, id LIMIT 1", inWorkspace)
                    ?: insert("island", de.dasdarki.atoll.data.newSyncId(), "workspace_id" to inWorkspace, "name" to "Tabs", "position" to 0)
                val target = rows("SELECT sync_id FROM island WHERE id = ?", island) { it.getString(0) }.firstOrNull() ?: return false
                record.copy(island = target)
            }
            else -> return false
        }
        return write(change.copy(record = moved), applied, touched)
    }

    private fun sortContainer(container: Container) {
        val (select, table, parent) = when (container) {
            Container.Workspaces -> Triple("SELECT id, sync_order FROM workspace ORDER BY position, id", "workspace", null)
            is Container.Islands -> Triple(
                "SELECT id, sync_order FROM island WHERE workspace_id = ? ORDER BY position, id", "island", container.workspace,
            )
            is Container.Tabs -> Triple("SELECT id, sync_order FROM tab WHERE island_id = ? ORDER BY position, id", "tab", container.island)
        }
        val current = if (parent == null) {
            rows(select) { it.getLong(0) to it.getStringOrNull(1) }
        } else {
            rows(select, parent) { it.getLong(0) to it.getStringOrNull(1) }
        }
        val keyed = current.filter { !it.second.isNullOrEmpty() }
            .sortedWith(compareBy({ it.second }, { it.first }))
            .map { it.first }
            .iterator()
        val order = current.map { (id, key) -> if (key.isNullOrEmpty()) id else keyed.next() }
        order.forEachIndexed { position, id ->
            db.execSQL("UPDATE $table SET position = ? WHERE id = ?", arrayOf<Any>(position, id))
        }
    }

    private fun fixKeys(kind: Kind, sql: String, parent: Long? = null): List<Pair<Kind, String>> {
        val current = if (parent == null) {
            rows(sql) { Triple(it.getLong(0), it.getString(1), it.getStringOrNull(2)) }
        } else {
            rows(sql, parent) { Triple(it.getLong(0), it.getString(1), it.getStringOrNull(2)) }
        }
        val fixed = Order.orderKeys(current.map { it.third?.takeIf(String::isNotEmpty) })
        val changed = mutableListOf<Pair<Kind, String>>()
        current.zip(fixed).forEach { (row, key) ->
            if (row.third != key) {
                db.execSQL("UPDATE ${kind.table} SET sync_order = ? WHERE id = ?", arrayOf<Any>(key, row.first))
                changed += kind to row.second
            }
        }
        return changed
    }

    private fun recordOf(kind: Kind, local: Long): Record? = when (kind) {
        Kind.Workspace -> rows("SELECT name, sync_order FROM workspace WHERE id = ?", local) {
            Record.Workspace(it.getString(0), it.getStringOrNull(1).orEmpty())
        }.firstOrNull()
        Kind.Island -> rows(
            "SELECT w.sync_id, i.name, i.color, i.collapsed, i.sync_order, i.last_used_at " +
                "FROM island i JOIN workspace w ON w.id = i.workspace_id WHERE i.id = ?",
            local,
        ) {
            Record.Island(it.getString(0), it.getString(1), it.getLong(2), it.getInt(3) != 0, it.getStringOrNull(4).orEmpty(), it.getLongOrNull(5))
        }.firstOrNull()
        Kind.Tab -> rows(
            "SELECT i.sync_id, t.url, t.title, t.pinned, t.sync_order, t.last_used_at, t.created_at " +
                "FROM tab t JOIN island i ON i.id = t.island_id WHERE t.id = ?",
            local,
        ) {
            Record.Tab(
                it.getString(0), it.getString(1), it.getStringOrNull(2), it.getInt(3) != 0, it.getStringOrNull(4).orEmpty(),
                it.getLongOrNull(5), it.getLong(6),
            )
        }.firstOrNull()
        Kind.ArchivedWorkspace -> rows(
            "SELECT w.sync_id, a.name, a.position FROM archived_workspace a LEFT JOIN workspace w ON w.id = a.workspace_id WHERE a.id = ?",
            local,
        ) { Record.ArchivedWorkspace(it.getStringOrNull(0), it.getString(1), it.getLong(2)) }.firstOrNull()
        Kind.ArchivedIsland -> rows(
            "SELECT aw.sync_id, i.sync_id, a.name, a.color, a.position FROM archived_island a " +
                "JOIN archived_workspace aw ON aw.id = a.archived_workspace_id LEFT JOIN island i ON i.id = a.island_id WHERE a.id = ?",
            local,
        ) { Record.ArchivedIsland(it.getString(0), it.getStringOrNull(1), it.getString(2), it.getLong(3), it.getLong(4)) }.firstOrNull()
        Kind.ArchivedTab -> rows(
            "SELECT ai.sync_id, a.url, a.title, a.pinned, a.position, a.last_used_at, a.created_at, a.archived_at, a.unused " +
                "FROM archived_tab a JOIN archived_island ai ON ai.id = a.archived_island_id WHERE a.id = ?",
            local,
        ) {
            Record.ArchivedTab(
                it.getString(0), it.getString(1), it.getStringOrNull(2), it.getInt(3) != 0, it.getLong(4),
                it.getLongOrNull(5), it.getLong(6), it.getLong(7), it.getInt(8) != 0,
            )
        }.firstOrNull()
    }

    private fun taken(table: String, column: String, local: Long, id: String): Boolean =
        rows("SELECT 1 FROM $table WHERE $column = ? AND sync_id != ?", local, id) { true }.isNotEmpty()

    private fun update(table: String, id: Long, vararg values: Pair<String, Any?>) {
        db.update(table, SQLiteDatabase.CONFLICT_ABORT, contentValues(*values), "id = ?", arrayOf<Any>(id))
    }

    private fun insert(table: String, syncId: String, vararg values: Pair<String, Any?>): Long =
        db.insert(table, SQLiteDatabase.CONFLICT_ABORT, contentValues("sync_id" to syncId, *values))

    private fun insertAtEnd(table: String, parentColumn: String, parent: Long, syncId: String, vararg values: Pair<String, Any?>) {
        val position = long("SELECT COALESCE(MAX(position) + 1, 0) FROM $table WHERE $parentColumn = ?", parent) ?: 0
        insert(table, syncId, "position" to position, *values)
    }

    private fun contentValues(vararg values: Pair<String, Any?>) = ContentValues().apply {
        values.forEach { (name, value) ->
            when (value) {
                null -> putNull(name)
                is String -> put(name, value)
                is Long -> put(name, value)
                is Int -> put(name, value)
                is Boolean -> put(name, if (value) 1 else 0)
                else -> error("cannot store $value")
            }
        }
    }

    private fun ids(sql: String): List<Long> = rows(sql) { it.getLong(0) }

    private fun long(sql: String, vararg arguments: Any): Long? =
        rows(sql, *arguments) { it.getLongOrNull(0) }.firstOrNull()

    private fun <T> rows(sql: String, vararg arguments: Any, map: (Cursor) -> T): List<T> =
        db.query(sql, arguments).use { cursor ->
            buildList { while (cursor.moveToNext()) add(map(cursor)) }
        }
}

private fun Cursor.getStringOrNull(index: Int): String? = if (isNull(index)) null else getString(index)

private fun Cursor.getLongOrNull(index: Int): Long? = if (isNull(index)) null else getLong(index)

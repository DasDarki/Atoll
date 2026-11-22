package de.dasdarki.atoll.sync

import android.util.Log
import de.dasdarki.atoll.data.AtollDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

enum class SyncMode(val wire: String) {
    ReadWrite("read_write"),
    Read("read"),
    ReadOnDemand("read_on_demand"),
    Off("off"),
    ;

    val listens get() = this == ReadWrite || this == Read

    companion object {
        fun parse(name: String?): SyncMode = entries.firstOrNull { it.wire == name } ?: ReadWrite
    }
}

/** What to do when this device and the server both hold data the first time they meet. */
enum class Choice { Merge, TakeServer, Upload }

sealed interface SyncCommand {
    data object Wake : SyncCommand

    /** Send and fetch now, or mirror in the reading modes. */
    data object Now : SyncCommand

    /** Mirror the server once, whatever the mode. */
    data object Mirror : SyncCommand

    data class Mode(val mode: SyncMode) : SyncCommand

    data class Link(val choice: Choice) : SyncCommand
}

/** What the engine tells the app. */
sealed interface Report {
    data class Synced(val sent: Int, val applied: Applied) : Report

    data class NeedsChoice(val localTabs: Int, val serverTabs: Int) : Report

    data class Failed(val reason: String) : Report

    data object SignedOut : Report

    /** The account was set up anew elsewhere; the engine stopped before touching anything. */
    data object KeyChanged : Report
}

/**
 * Keeps this device in step with the server, the same rules as the sync thread of the desktop:
 * changes rest two seconds before they go out, the event stream wakes it when another device
 * changed something, and the reading modes mirror the server.
 */
class SyncEngine(
    private val database: AtollDatabase,
    private val api: SyncApi,
    private val key: DataKey,
    /** Who and where this device is linked to, `<server>#<key id>`. */
    private val account: String,
    private val deviceName: String,
    initialMode: SyncMode,
    private val report: (Report) -> Unit,
) {
    private val commands = Channel<SyncCommand>(Channel.UNLIMITED)

    @Volatile
    private var mode = initialMode
    private var jobs = emptyList<Job>()
    private var woken = true
    private var lastPull = 0L
    private var restingUntil = 0L
    private var askedForChoice = false
    private var named = false
    private var keyChecked = false

    fun start(scope: CoroutineScope) {
        jobs = listOf(scope.launch(Dispatchers.IO) { work() }, scope.launch(Dispatchers.IO) { listen() })
    }

    fun stop() {
        jobs.forEach(Job::cancel)
        commands.close()
    }

    fun send(command: SyncCommand) {
        if (command is SyncCommand.Mode) mode = command.mode
        commands.trySend(command)
    }

    private suspend fun listen() {
        var pause = 2_000L
        while (currentCoroutineIsActive()) {
            if (!mode.listens) {
                delay(1_000)
                continue
            }
            try {
                api.listen { if (mode.listens) commands.trySend(SyncCommand.Wake) }
                pause = 2_000L
            } catch (error: ApiException) {
                pause = (pause * 2).coerceAtMost(60_000L)
            }
            delay(pause)
        }
    }

    private suspend fun currentCoroutineIsActive() = currentCoroutineContext().isActive

    private suspend fun work() {
        while (currentCoroutineIsActive()) {
            val command = withTimeoutOrNull(TICK) { commands.receiveCatching().getOrNull() }
            try {
                when (command) {
                    SyncCommand.Wake -> {
                        woken = true
                        tick()
                    }
                    SyncCommand.Now -> {
                        restingUntil = 0
                        when (mode) {
                            SyncMode.ReadWrite -> readWrite(now = true)
                            SyncMode.Read, SyncMode.ReadOnDemand -> mirror()
                            SyncMode.Off -> {}
                        }
                    }
                    SyncCommand.Mirror -> {
                        restingUntil = 0
                        mirror()
                    }
                    is SyncCommand.Mode -> {
                        askedForChoice = false
                        woken = true
                        tick()
                    }
                    is SyncCommand.Link -> link(command.choice, null)
                    null -> tick()
                }
            } catch (error: ApiException.SignedOut) {
                report(Report.SignedOut)
                return
            } catch (error: ApiException.KeyChanged) {
                Log.w(TAG, "the key of the account changed, sync stops")
                report(Report.KeyChanged)
                return
            } catch (error: ApiException) {
                Log.i(TAG, "sync round failed: ${error.message}")
                restingUntil = System.currentTimeMillis() + RETRY_AFTER
                report(Report.Failed(error.message ?: error.javaClass.simpleName))
            }
        }
    }

    private suspend fun tick() {
        if (System.currentTimeMillis() < restingUntil) return
        restingUntil = 0
        if (!keyChecked && mode != SyncMode.Off) checkKey()
        when (mode) {
            SyncMode.ReadWrite -> readWrite(now = false)
            SyncMode.Read -> if (pullDue()) {
                if (transaction { it.outbox() }.isEmpty()) pullReporting(0) else mirror()
            }
            SyncMode.ReadOnDemand, SyncMode.Off -> {}
        }
    }

    /** Makes sure the server still keeps the key this device holds, before anything is mirrored. */
    private suspend fun checkKey() {
        val stored = api.key()
        if (stored == null || (stored.keyId.isNotEmpty() && stored.keyId != key.id)) throw ApiException.KeyChanged()
        keyChecked = true
    }

    private fun pullDue() = woken || System.currentTimeMillis() - lastPull >= PULL_EVERY

    private suspend fun readWrite(now: Boolean) {
        if (!linked()) {
            if (!askedForChoice) firstMeeting()
            return
        }
        nameOnce()
        val sent = push(now)
        if (now || sent > 0 || pullDue()) pullReporting(sent)
    }

    private suspend fun nameOnce() {
        if (named) return
        try {
            api.nameDevice(deviceName)
            named = true
        } catch (error: ApiException) {
            Log.d(TAG, "the device could not be named: ${error.message}")
        }
    }

    private suspend fun linked(): Boolean = transaction { it.controlRow().second } == account

    /** The first round with this account: decides alone where that is clear, otherwise asks. */
    private suspend fun firstMeeting() {
        val snapshot = api.snapshot()
        val serverTabs = snapshot.records.count { it.kind == Kind.Tab }
        val localTabs = transaction { replica -> replica.records() }.count { (kind, _, record) ->
            kind == Kind.ArchivedTab || (record is Record.Tab && record.url.isNotEmpty())
        }
        when {
            snapshot.records.isEmpty() -> link(Choice.Upload, snapshot)
            localTabs == 0 -> link(Choice.TakeServer, snapshot)
            else -> {
                askedForChoice = true
                report(Report.NeedsChoice(localTabs, serverTabs))
            }
        }
    }

    /** Joins this device to the account in the way chosen, on the snapshot the choice was made on. */
    private suspend fun link(choice: Choice, given: Snapshot?) {
        val snapshot = given ?: api.snapshot()
        val server = openAll(snapshot.records)
        val serverIds = server.map { it.first to it.second }.toHashSet()
        var applied = Applied()
        when (choice) {
            Choice.TakeServer -> applied = transaction { replica ->
                replica.mirror(server).also { replica.clearOutbox() }
            }
            Choice.Merge -> {
                applied = transaction { replica ->
                    val adopted = HashSet<Long>()
                    val workspaces = replica.workspaces()
                    for ((kind, id, record) in server) {
                        if (kind != Kind.Workspace || record !is Record.Workspace) continue
                        if (replica.localId(Kind.Workspace, id) != null) continue
                        val match = workspaces.firstOrNull { (local, name) ->
                            name == record.name && local !in adopted &&
                                (Kind.Workspace to replica.syncIdOfWorkspace(local)) !in serverIds
                        }
                        if (match != null) {
                            replica.adoptWorkspace(match.first, id)
                            adopted += match.first
                        }
                    }
                    replica.apply(server.map { (kind, id, record) -> Incoming(kind, id, record) })
                }
                sendAll { kind, id -> (kind to id) !in serverIds }
            }
            Choice.Upload -> {
                val local = transaction { replica -> replica.records() }.map { it.first to it.second }.toHashSet()
                val removals = serverIds.filter { it !in local }.map { (kind, id) -> Change(kind, id, null) }
                removals.chunked(PUSH_CHUNK).forEach { api.push(key.id, it) }
                sendAll { _, _ -> true }
            }
        }
        transaction { replica ->
            replica.clearOutbox()
            replica.setControl(cursor = snapshot.cursor, linked = account)
        }
        askedForChoice = false
        lastPull = System.currentTimeMillis()
        Log.i(TAG, "this device joined the account: $choice")
        report(Report.Synced(0, applied))
    }

    private suspend fun sendAll(wanted: (Kind, String) -> Boolean): Int {
        val changes = transaction { replica ->
            replica.giveOrderKeys()
            replica.records()
        }.filter { (kind, id, _) -> wanted(kind, id) }
            .map { (kind, id, record) -> Change(kind, id, encode(key.sealRecord(id, record))) }
        changes.chunked(PUSH_CHUNK).forEach { api.push(key.id, it) }
        return changes.size
    }

    /** Sends what changed here, once it has rested, or at once when asked to. */
    private suspend fun push(now: Boolean): Int {
        val entries = transaction { it.outbox() }
        if (entries.isEmpty()) return 0
        val newest = entries.maxOf { it.changedAt }
        if (!now && System.currentTimeMillis() - newest < SETTLE) return 0
        val changes = transaction { replica ->
            val due = sortedSetOf<Pair<Kind, String>>(compareBy({ it.first.ordinal }, { it.second }))
            entries.forEach { entry -> Kind.parse(entry.kind)?.let { due += it to entry.syncId } }
            due += replica.giveOrderKeys()
            due.map { (kind, id) ->
                Change(kind, id, replica.record(kind, id)?.let { encode(key.sealRecord(id, it)) })
            }
        }
        changes.chunked(PUSH_CHUNK).forEach { api.push(key.id, it) }
        transaction { it.forget(entries) }
        return changes.size
    }

    private suspend fun pullReporting(sent: Int) {
        try {
            report(Report.Synced(sent, pullChanges()))
        } catch (error: ApiException.ResyncRequired) {
            checkKey()
            push(now = true)
            mirrorReporting(sent)
        }
    }

    private suspend fun pullChanges(): Applied {
        woken = false
        var cursor = transaction { it.controlRow().first }
        val total = Applied()
        while (true) {
            val page = api.changes(cursor)
            val incoming = page.changes.filter { it.device != api.device }.mapNotNull(::open)
            val next = page.cursor
            total.add(
                transaction { replica ->
                    replica.apply(incoming).also { replica.setControl(cursor = next, linked = null) }
                },
            )
            cursor = next
            if (!page.more) break
        }
        lastPull = System.currentTimeMillis()
        return total
    }

    private suspend fun mirror() {
        checkKey()
        mirrorReporting(0)
    }

    /** Makes this device hold exactly what the server holds. */
    private suspend fun mirrorReporting(sent: Int) {
        woken = false
        val snapshot = api.snapshot()
        val records = openAll(snapshot.records)
        val applied = transaction { replica ->
            replica.mirror(records).also {
                replica.clearOutbox()
                replica.setControl(cursor = snapshot.cursor, linked = null)
            }
        }
        lastPull = System.currentTimeMillis()
        report(Report.Synced(sent, applied))
    }

    /** Opens one stored change; one that does not open is passed over. */
    private fun open(stored: Stored): Incoming? {
        val data = stored.data ?: return Incoming(stored.kind, stored.id, null)
        return try {
            Incoming(stored.kind, stored.id, key.openRecord(stored.kind, stored.id, decode(data)))
        } catch (error: Exception) {
            Log.w(TAG, "a ${stored.kind.wire} could not be opened: ${error.message}")
            null
        }
    }

    private fun openAll(stored: List<Stored>): List<Triple<Kind, String, Record>> =
        stored.mapNotNull(::open).mapNotNull { incoming -> incoming.record?.let { Triple(incoming.kind, incoming.id, it) } }

    private suspend fun <T> transaction(block: (Replica) -> T): T = withContext(Dispatchers.IO) {
        database.runInTransaction<T> { block(Replica(database.openHelper.writableDatabase)) }
    }

    private companion object {
        const val TAG = "AtollSync"
        const val TICK = 2_000L
        const val SETTLE = 2_000L
        const val PULL_EVERY = 60_000L
        const val RETRY_AFTER = 30_000L
        const val PUSH_CHUNK = 500
    }
}

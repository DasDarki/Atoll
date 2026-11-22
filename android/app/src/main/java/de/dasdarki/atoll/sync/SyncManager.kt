package de.dasdarki.atoll.sync

import android.os.Build
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import de.dasdarki.atoll.AtollApplication
import de.dasdarki.atoll.R
import de.dasdarki.atoll.account.AccountState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.TimeUnit

/** Where the key of the account stands on this device. */
sealed interface KeyState {
    /** Not signed in, or not asked yet. */
    data object Unknown : KeyState

    data object Checking : KeyState

    data class Unreachable(val reason: String) : KeyState

    /** Sync was never set up for the account. */
    data object Missing : KeyState

    /** Sync is set up, this device does not hold the key yet. */
    data class Locked(val stored: StoredKey) : KeyState

    /** A passphrase is being turned into a key. */
    data object Working : KeyState

    data object Ready : KeyState
}

data class SyncStatus(
    val key: KeyState = KeyState.Unknown,
    val running: Boolean = false,
    val lastSynced: Long? = null,
    val failure: String? = null,
    /** Tabs here and on the server while the user has not chosen how they come together. */
    val choice: Pair<Int, Int>? = null,
    val devices: List<Device> = emptyList(),
    /** The recovery key while it is shown. */
    val recoveryKey: String? = null,
    val error: String? = null,
)

/** Atoll Sync on this device: the key, the engine and what it reports. Lives as long as the app. */
class SyncManager(private val app: AtollApplication) {
    private val scope = app.scope
    private val account = app.account
    private val settings = app.settings
    private var engine: SyncEngine? = null
    private var deviceNameSent: String? = null

    private val mutableStatus = MutableStateFlow(SyncStatus())
    val status: StateFlow<SyncStatus> = mutableStatus

    private val mutableApplied = MutableSharedFlow<Applied>(extraBufferCapacity = 16)

    /** What other devices changed, after it was written here. */
    val applied: SharedFlow<Applied> = mutableApplied

    private val reports = MutableSharedFlow<Report>(extraBufferCapacity = 16)

    val mode: SyncMode get() = SyncMode.parse(settings.syncMode)

    val deviceName: String get() = settings.syncDeviceName.ifBlank { Build.MODEL }

    init {
        scope.launch {
            var signedIn = false
            account.state.collect { state ->
                val now = state is AccountState.SignedIn
                if (now && !signedIn) signedIn()
                if (state == AccountState.SignedOut && signedIn) signedOut()
                signedIn = now || state == AccountState.Checking && signedIn
            }
        }
    }

    private fun api(): SyncApi? {
        val server = account.server() ?: return null
        return SyncApi(app.http, account, server, settings.syncDeviceId)
    }

    private fun storedKey(): DataKey? = account.vault.loadDataKey()?.let(::DataKey)

    private fun signedIn() {
        if (storedKey() != null) {
            mutableStatus.update { it.copy(key = KeyState.Ready) }
            startEngine()
        } else {
            checkKey()
        }
    }

    private fun signedOut() {
        stopEngine()
        account.vault.clearDataKey()
        mutableStatus.value = SyncStatus()
        WorkManager.getInstance(app).cancelUniqueWork(WORK)
    }

    /** Asks the server whether sync is set up for the account. */
    fun checkKey() {
        val api = api() ?: return
        mutableStatus.update { it.copy(key = KeyState.Checking) }
        scope.launch {
            val key = try {
                api.key()?.let { KeyState.Locked(it) } ?: KeyState.Missing
            } catch (error: ApiException.SignedOut) {
                return@launch
            } catch (error: ApiException) {
                KeyState.Unreachable(error.message.orEmpty())
            }
            mutableStatus.update { it.copy(key = key) }
        }
    }

    /** Asks again when what this device knows may be outdated. */
    fun recheckKey() {
        val key = mutableStatus.value.key
        if (key == KeyState.Missing || key is KeyState.Unreachable) checkKey()
    }

    /** Sets sync up: makes the key, wraps it with the passphrase and puts it on the server. */
    fun setUp(passphrase: String, repeated: String) {
        if (mutableStatus.value.key != KeyState.Missing) return
        if (!validPassphrase(passphrase, repeated)) return
        val api = api() ?: return
        working()
        scope.launch {
            try {
                val key = DataKey.generate()
                val envelope = withContext(Dispatchers.Default) { KeyEnvelope.wrap(key, passphrase) }
                api.putKey(PutKey.of(envelope, replaces = null))
                mutableStatus.update { it.copy(recoveryKey = key.recoveryKey()) }
                unlocked(key)
            } catch (error: ApiException.KeyConflict) {
                checkKey()
                error(R.string.sync_conflict)
            } catch (error: ApiException) {
                mutableStatus.update { it.copy(key = KeyState.Missing) }
                error(R.string.sync_set_up_failed, error.message)
            }
        }
    }

    /** Opens the key with the passphrase or the recovery key. */
    fun unlock(secret: String) {
        val stored = (mutableStatus.value.key as? KeyState.Locked)?.stored ?: return
        if (secret.isBlank()) {
            error(R.string.sync_enter_secret)
            return
        }
        working()
        scope.launch {
            val key = withContext(Dispatchers.Default) {
                runCatching {
                    val recovered = runCatching { DataKey.fromRecoveryKey(secret) }.getOrNull()
                    when {
                        recovered == null -> stored.envelope().unwrap(secret)
                        stored.keyId.isEmpty() || stored.keyId == recovered.id -> recovered
                        else -> throw WrongKeyException("another key")
                    }
                }.getOrNull()
            }
            if (key == null) {
                mutableStatus.update { it.copy(key = KeyState.Locked(stored)) }
                error(R.string.sync_wrong_secret)
            } else {
                unlocked(key)
            }
        }
    }

    private fun unlocked(key: DataKey) {
        account.vault.saveDataKey(key.bytes())
        mutableStatus.update { it.copy(key = KeyState.Ready, error = null) }
        startEngine()
        refreshDevices()
    }

    fun changePassphrase(passphrase: String, repeated: String, done: () -> Unit) {
        val key = storedKey() ?: return
        if (!validPassphrase(passphrase, repeated)) return
        val api = api() ?: return
        mutableStatus.update { it.copy(error = null) }
        scope.launch {
            try {
                val stored = api.key() ?: throw ApiException.KeyChanged()
                if (stored.keyId.isNotEmpty() && stored.keyId != key.id) throw ApiException.KeyChanged()
                val envelope = withContext(Dispatchers.Default) { KeyEnvelope.wrap(key, passphrase) }
                api.putKey(PutKey.of(envelope, replaces = stored.version))
                done()
            } catch (error: ApiException.KeyChanged) {
                keyChanged()
            } catch (error: ApiException.KeyConflict) {
                error(R.string.sync_passphrase_conflict)
            } catch (error: ApiException) {
                error(R.string.sync_change_failed, error.message)
            }
        }
    }

    fun showRecoveryKey() {
        mutableStatus.update { it.copy(recoveryKey = storedKey()?.recoveryKey()) }
    }

    fun hideRecoveryKey() {
        mutableStatus.update { it.copy(recoveryKey = null) }
    }

    /** Removes everything the account keeps on the server. What is on the devices stays. */
    fun reset() {
        val api = api() ?: return
        stopEngine()
        working()
        scope.launch {
            try {
                api.reset()
                account.vault.clearDataKey()
                mutableStatus.update { it.copy(key = KeyState.Missing, recoveryKey = null, devices = emptyList(), choice = null) }
            } catch (error: ApiException) {
                mutableStatus.update { it.copy(key = KeyState.Ready) }
                startEngine()
                error(R.string.sync_reset_failed, error.message)
            }
        }
    }

    fun setMode(mode: SyncMode) {
        settings.syncMode = mode.wire
        val running = engine
        when {
            running != null && mode == SyncMode.Off -> stopEngine()
            running != null -> {
                mutableStatus.update { it.copy(choice = null) }
                running.send(SyncCommand.Mode(mode))
                schedule()
            }
            else -> startEngine()
        }
    }

    fun setDeviceName(name: String) {
        settings.syncDeviceName = name
    }

    /** Tells the server the name of this device, when it changed since it was last told. */
    fun sendDeviceName() {
        val name = deviceName
        if (mutableStatus.value.key != KeyState.Ready || name == deviceNameSent) return
        val api = api() ?: return
        scope.launch {
            runCatching { api.nameDevice(name) }.onSuccess {
                deviceNameSent = name
                refreshDevices()
            }
        }
    }

    fun refreshDevices() {
        if (mutableStatus.value.key != KeyState.Ready) return
        val api = api() ?: return
        scope.launch {
            runCatching { api.devices() }.onSuccess { devices -> mutableStatus.update { it.copy(devices = devices) } }
        }
    }

    fun forgetDevice(id: String) {
        val api = api() ?: return
        scope.launch {
            runCatching { api.forgetDevice(id) }
            refreshDevices()
        }
    }

    fun syncNow(): Boolean = engine?.send(SyncCommand.Now) != null

    fun mirror(): Boolean = engine?.send(SyncCommand.Mirror) != null

    fun link(choice: Choice) {
        val running = engine ?: return
        running.send(SyncCommand.Link(choice))
        mutableStatus.update { it.copy(choice = null) }
    }

    /** One round for the background job: sends and fetches, then waits for the answer. */
    suspend fun syncOnce(): Boolean {
        if (mode == SyncMode.Off || mode == SyncMode.ReadOnDemand) return true
        account.state.first { it is AccountState.SignedIn || it == AccountState.SignedOut }
        val running = engine ?: return mutableStatus.value.key != KeyState.Ready
        running.send(SyncCommand.Now)
        val answer = withTimeoutOrNull(60_000) {
            reports.first { it is Report.Synced || it is Report.Failed || it is Report.NeedsChoice }
        }
        return answer !is Report.Failed
    }

    private fun startEngine() {
        stopEngine()
        val key = storedKey() ?: return
        val api = api() ?: return
        if (mode == SyncMode.Off || mutableStatus.value.key != KeyState.Ready) return
        val server = account.server() ?: return
        deviceNameSent = deviceName
        lateinit var started: SyncEngine
        started = SyncEngine(app.database, api, key, "$server#${key.id}", deviceName, mode) { report ->
            scope.launch { if (engine === started) handle(report) }
        }
        engine = started
        mutableStatus.update { it.copy(running = true, failure = null) }
        started.start(scope)
        schedule()
    }

    private fun stopEngine() {
        engine?.stop()
        engine = null
        mutableStatus.update { it.copy(running = false) }
    }

    private fun handle(report: Report) {
        reports.tryEmit(report)
        when (report) {
            is Report.Synced -> {
                mutableStatus.update { it.copy(lastSynced = System.currentTimeMillis(), failure = null) }
                if (report.applied.changed > 0) mutableApplied.tryEmit(report.applied)
            }
            is Report.NeedsChoice -> mutableStatus.update { it.copy(choice = report.localTabs to report.serverTabs) }
            is Report.Failed -> mutableStatus.update { it.copy(failure = report.reason) }
            Report.SignedOut -> stopEngine()
            Report.KeyChanged -> keyChanged()
        }
    }

    private fun keyChanged() {
        stopEngine()
        account.vault.clearDataKey()
        mutableStatus.update { it.copy(recoveryKey = null, error = app.getString(R.string.sync_key_changed)) }
        checkKey()
    }

    /** Keeps the data in step while the app is closed, every quarter of an hour with a network. */
    private fun schedule() {
        val request = PeriodicWorkRequestBuilder<SyncWorker>(15, TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(app).enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    private fun validPassphrase(passphrase: String, repeated: String): Boolean = when {
        passphrase.length < MIN_PASSPHRASE -> {
            error(R.string.sync_passphrase_short, MIN_PASSPHRASE)
            false
        }
        passphrase != repeated -> {
            error(R.string.sync_passphrase_mismatch)
            false
        }
        else -> true
    }

    private fun working() = mutableStatus.update { it.copy(key = KeyState.Working, error = null) }

    private fun error(id: Int, vararg arguments: Any?) =
        mutableStatus.update { it.copy(error = app.getString(id, *arguments)) }

    private companion object {
        const val WORK = "atoll-sync"
        const val MIN_PASSPHRASE = 8
    }
}

/** Runs one sync round while the app is closed. */
class SyncWorker(context: android.content.Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val app = applicationContext as AtollApplication
        return if (app.sync.syncOnce()) Result.success() else Result.retry()
    }
}

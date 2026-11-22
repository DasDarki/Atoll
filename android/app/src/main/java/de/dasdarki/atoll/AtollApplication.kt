package de.dasdarki.atoll

import android.app.Application
import de.dasdarki.atoll.account.Account
import de.dasdarki.atoll.data.AtollDatabase
import de.dasdarki.atoll.browser.HostBlocker
import de.dasdarki.atoll.data.BrowserStore
import de.dasdarki.atoll.sync.SyncManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/** Holds what lives as long as the app: the database, the settings and the account. */
class AtollApplication : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val http: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    val settings by lazy { Settings(this) }

    val database by lazy { AtollDatabase.open(this) }

    val store by lazy { BrowserStore(database) }

    val account by lazy { Account(this, http, scope) { settings.syncServer }.also { it.resume() } }

    val sync by lazy { SyncManager(this) }

    val blocker by lazy { HostBlocker(this, http, scope).also { it.enabled = settings.blockerEnabled; it.start() } }
}

package de.dasdarki.atoll.account

import android.content.Context
import android.net.Uri
import android.util.Base64
import androidx.browser.customtabs.CustomTabsClient
import androidx.browser.customtabs.CustomTabsIntent
import androidx.core.content.edit
import androidx.core.net.toUri
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.security.MessageDigest
import java.security.SecureRandom

sealed interface AccountState {
    data object SignedOut : AccountState

    /** The sign-in of the last run is being checked. */
    data object Checking : AccountState

    data object SigningIn : AccountState

    /** [name] is `null` while Onyx could not be asked. */
    data class SignedIn(val name: String?) : AccountState
}

/**
 * The account of Atoll Sync: signing in with Onyx in the browser of the system, staying signed in
 * between runs and signing out. Renewing tokens happens one caller at a time, because Onyx ends a
 * sign-in whose refresh token is used twice.
 */
class Account(
    context: Context,
    http: OkHttpClient,
    private val scope: CoroutineScope,
    private val serverAddress: () -> String,
) {
    private val onyx = Onyx(http)
    /** Where the sign-in and the data key of sync are kept. */
    val vault = TokenVault(context)
    private val pending = context.getSharedPreferences("sign_in", Context.MODE_PRIVATE)
    private val renewing = Mutex()
    private var session: SavedSession? = null
    private var access: Pair<String, Long>? = null

    private val mutableState = MutableStateFlow<AccountState>(AccountState.SignedOut)
    val state: StateFlow<AccountState> = mutableState

    private val mutableError = MutableStateFlow<String?>(null)

    /** Why the last sign-in failed, `null` when it did not. */
    val error: StateFlow<String?> = mutableError

    /** Called with a message when Onyx ended the sign-in elsewhere. */
    var onSignedOutElsewhere: () -> Unit = {}

    /** Picks the sign-in of the last run back up and checks it in the background. */
    fun resume() {
        val saved = vault.load() ?: return
        session = saved
        mutableState.value = AccountState.Checking
        scope.launch {
            mutableState.value = try {
                val profile = withContext(Dispatchers.IO) { onyx.profile(config(saved), accessToken()) }
                remember(profile.name)
                AccountState.SignedIn(profile.name)
            } catch (error: SignedOutException) {
                onSignedOutElsewhere()
                AccountState.SignedOut
            } catch (error: UnavailableException) {
                AccountState.SignedIn(saved.name)
            }
        }
    }

    /**
     * Opens the sign-in page of Onyx in a custom tab of another browser. Without one, [openHere]
     * shows it in Atoll itself, which catches the way back in [handleRedirect] as well.
     */
    fun signIn(context: Context, openHere: (String) -> Unit) {
        if (mutableState.value != AccountState.SignedOut) return
        val address = serverAddress().trim().trimEnd('/')
        mutableError.value = null
        mutableState.value = AccountState.SigningIn
        scope.launch {
            try {
                val config = withContext(Dispatchers.IO) { onyx.serverConfig(address) }
                val verifier = randomText(32)
                val state = randomText(16)
                pending.edit(commit = true) {
                    putString("server", address)
                    putString("issuer", config.issuer)
                    putString("client_id", config.clientId)
                    putString("verifier", verifier)
                    putString("state", state)
                }
                val url = "${config.issuer}/oauth/authorize".toUri().buildUpon()
                    .appendQueryParameter("response_type", "code")
                    .appendQueryParameter("client_id", config.clientId)
                    .appendQueryParameter("redirect_uri", REDIRECT_URI)
                    .appendQueryParameter("scope", SCOPES)
                    .appendQueryParameter("state", state)
                    .appendQueryParameter("code_challenge", challengeOf(verifier))
                    .appendQueryParameter("code_challenge_method", "S256")
                    .build()
                val browser = CustomTabsClient.getPackageName(context, null)
                    ?.takeIf { it != context.packageName }
                if (browser == null) {
                    openHere(url.toString())
                } else {
                    CustomTabsIntent.Builder().build()
                        .apply { intent.setPackage(browser) }
                        .launchUrl(context, url)
                }
            } catch (error: Exception) {
                mutableError.value = error.message
                mutableState.value = AccountState.SignedOut
            }
        }
    }

    fun cancelSignIn() {
        if (mutableState.value == AccountState.SigningIn) {
            pending.edit(commit = true) { clear() }
            mutableState.value = AccountState.SignedOut
        }
    }

    /** Whether [uri] is the way back from Onyx; finishes the sign-in when it is. */
    fun handleRedirect(uri: Uri): Boolean {
        if (uri.scheme != "atoll" || uri.host != "auth" || uri.path != "/callback") return false
        val expected = pending.getString("state", null)
        val verifier = pending.getString("verifier", null)
        val address = pending.getString("server", null)
        val issuer = pending.getString("issuer", null)
        val clientId = pending.getString("client_id", null)
        pending.edit(commit = true) { clear() }
        val code = uri.getQueryParameter("code")
        if (expected == null || verifier == null || address == null || issuer == null || clientId == null ||
            uri.getQueryParameter("state") != expected || code == null
        ) {
            mutableError.value = uri.getQueryParameter("error_description") ?: uri.getQueryParameter("error")
            mutableState.value = AccountState.SignedOut
            return true
        }
        val config = ServerConfig(issuer, clientId)
        mutableState.value = AccountState.SigningIn
        scope.launch {
            try {
                val profile = withContext(Dispatchers.IO) {
                    val tokens = onyx.exchange(config, code, REDIRECT_URI, verifier)
                    renewing.withLock {
                        keep(SavedSession(address, issuer, clientId, tokens.refresh))
                        access = tokens.access to tokens.expiresAt
                    }
                    onyx.profile(config, tokens.access)
                }
                remember(profile.name)
                mutableState.value = AccountState.SignedIn(profile.name)
            } catch (error: Exception) {
                mutableError.value = error.message
                mutableState.value = AccountState.SignedOut
            }
        }
        return true
    }

    /**
     * A valid access token, renewed when it is about to run out. Blocks while renewing. Throws
     * [SignedOutException] once the sign-in is gone, and the kept one is forgotten then.
     */
    suspend fun accessToken(): String = renewing.withLock {
        val saved = session ?: throw SignedOutException("not signed in")
        access?.let { (token, expiresAt) ->
            if (expiresAt - System.currentTimeMillis() > RENEW_BEFORE_MILLIS) return@withLock token
        }
        try {
            val tokens = withContext(Dispatchers.IO) { onyx.refresh(config(saved), saved.refresh) }
            keep(saved.copy(refresh = tokens.refresh))
            access = tokens.access to tokens.expiresAt
            tokens.access
        } catch (error: SignedOutException) {
            forget()
            mutableState.value = AccountState.SignedOut
            throw error
        }
    }

    /** Forgets the access token after the server refused it, so the next one is fresh. */
    fun accessRefused() {
        access = null
    }

    /** Ends the sign-in here at once and at Onyx in the background. */
    fun signOut() {
        val saved = session ?: return
        forget()
        mutableState.value = AccountState.SignedOut
        scope.launch(Dispatchers.IO) {
            runCatching { onyx.revoke(config(saved), saved.refresh) }
        }
    }

    /** The sync server this sign-in belongs to. */
    fun server(): String? = session?.server

    private fun keep(saved: SavedSession) {
        session = saved
        vault.save(saved)
    }

    private fun remember(name: String) {
        session?.let { keep(it.copy(name = name)) }
    }

    private fun forget() {
        session = null
        access = null
        vault.clear()
    }

    private fun config(saved: SavedSession) = ServerConfig(saved.issuer, saved.clientId)

    private companion object {
        const val REDIRECT_URI = "atoll://auth/callback"
        const val SCOPES = "openid username avatar"
        const val RENEW_BEFORE_MILLIS = 60_000L

        fun randomText(bytes: Int): String {
            val random = ByteArray(bytes).also { SecureRandom().nextBytes(it) }
            return Base64.encodeToString(random, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
        }

        fun challengeOf(verifier: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray())
            return Base64.encodeToString(digest, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
        }
    }
}

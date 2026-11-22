package de.dasdarki.atoll.sync

import de.dasdarki.atoll.account.Account
import de.dasdarki.atoll.account.SignedOutException
import de.dasdarki.atoll.account.UnavailableException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Why a call to the sync server did not work. */
sealed class ApiException(message: String) : Exception(message) {
    class SignedOut : ApiException("signed out")

    class ResyncRequired : ApiException("the changes are gone, the snapshot has to be read")

    class NoKey : ApiException("sync is not set up for this account")

    class KeyConflict : ApiException("another device set the key first")

    class KeyChanged : ApiException("the account was set up anew with another key")

    class Unavailable(reason: String) : ApiException(reason)

    class Refused(reason: String) : ApiException(reason)
}

/** The calls to the sync server. A refused access token is renewed once and the call repeated. */
class SyncApi(
    private val http: OkHttpClient,
    private val account: Account,
    private val server: String,
    val device: String,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val streams = http.newBuilder().readTimeout(0, TimeUnit.MILLISECONDS).build()

    /** The wrapped key, `null` while sync is not set up for the account. */
    suspend fun key(): StoredKey? = try {
        json.decodeFromString<StoredKey>(call("GET", "/v1/key"))
    } catch (error: ApiException.NoKey) {
        null
    }

    suspend fun putKey(put: PutKey): StoredKey = json.decodeFromString(call("PUT", "/v1/key", json.encodeToString(put)))

    suspend fun push(keyId: String, changes: List<Change>): Long =
        json.decodeFromString<Pushed>(call("POST", "/v1/changes", json.encodeToString(Push(changes, keyId)))).revision

    suspend fun changes(since: Long): Changes = json.decodeFromString(call("GET", "/v1/changes?since=$since"))

    suspend fun snapshot(): Snapshot = json.decodeFromString(call("GET", "/v1/snapshot"))

    suspend fun devices(): List<Device> = json.decodeFromString(call("GET", "/v1/devices"))

    suspend fun nameDevice(name: String) {
        call("PUT", "/v1/devices/self", json.encodeToString(DeviceName(name)))
    }

    suspend fun forgetDevice(id: String) {
        call("DELETE", "/v1/devices/$id")
    }

    /** Removes everything the account keeps on the server, the key included. */
    suspend fun reset() {
        call("DELETE", "/v1/account")
    }

    /** Listens to the event stream, calling [changed] for every revision told, until it ends. */
    suspend fun listen(changed: (Long) -> Unit) = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url("$server/v1/events")
            .header("Authorization", "Bearer ${token()}")
            .header(DEVICE_HEADER, device)
            .build()
        val call = streams.newCall(request)
        try {
            call.execute().use { response ->
                if (response.code == 401) {
                    account.accessRefused()
                    throw ApiException.Unavailable("the token was refused")
                }
                if (response.code != 200) throw ApiException.Unavailable("the event stream answered ${response.code}")
                val source = response.body.source()
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val line = source.readUtf8Line() ?: break
                    if (line.startsWith("data:")) {
                        runCatching { json.decodeFromString<Event>(line.removePrefix("data:").trim()) }
                            .onSuccess { changed(it.revision) }
                    }
                }
            }
        } catch (error: IOException) {
            throw ApiException.Unavailable(error.message ?: "the event stream closed")
        } finally {
            call.cancel()
        }
    }

    private suspend fun token(): String = try {
        account.accessToken()
    } catch (error: SignedOutException) {
        throw ApiException.SignedOut()
    } catch (error: UnavailableException) {
        throw ApiException.Unavailable(error.message ?: "Onyx cannot be reached")
    }

    private suspend fun call(method: String, path: String, body: String? = null): String = withContext(Dispatchers.IO) {
        repeat(2) { attempt ->
            val request = Request.Builder()
                .url("$server$path")
                .header("Authorization", "Bearer ${token()}")
                .header(DEVICE_HEADER, device)
                .method(method, body?.toRequestBody(JSON) ?: if (method == "PUT" || method == "POST") "{}".toRequestBody(JSON) else null)
                .build()
            val (status, text) = try {
                http.newCall(request).execute().use { it.code to it.body.string() }
            } catch (error: IOException) {
                throw ApiException.Unavailable(error.message ?: "the sync server cannot be reached")
            }
            if (status == 401 && attempt == 0) {
                account.accessRefused()
                return@repeat
            }
            return@withContext classify(status, text)
        }
        throw ApiException.SignedOut()
    }

    private fun classify(status: Int, text: String): String {
        if (status in 200..299) return text
        val body = runCatching { json.decodeFromString<ErrorBody>(text) }.getOrNull()
        throw when (body?.error) {
            "unauthorized" -> ApiException.SignedOut()
            "resync_required" -> ApiException.ResyncRequired()
            "no_key" -> ApiException.NoKey()
            "key_conflict" -> ApiException.KeyConflict()
            "key_changed" -> ApiException.KeyChanged()
            "rate_limited", "internal" -> ApiException.Unavailable(body.message)
            null -> if (status >= 500 || status == 429) {
                ApiException.Unavailable("the server answered $status")
            } else {
                ApiException.Refused("the server answered $status")
            }
            else -> ApiException.Refused(body.message)
        }
    }

    private companion object {
        const val DEVICE_HEADER = "Atoll-Device"
        val JSON = "application/json".toMediaType()
    }
}

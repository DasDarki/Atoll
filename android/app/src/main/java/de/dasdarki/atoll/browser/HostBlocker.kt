package de.dasdarki.atoll.browser

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File

/** Where the list stands, for the settings. */
data class BlocklistState(val hosts: Int = 0, val updatedAt: Long? = null, val updating: Boolean = false, val failed: Boolean = false)

/**
 * Blocks ads and trackers by host name, from a hosts list kept on the device and renewed weekly.
 * Lighter than the filter lists of the desktop: only whole hosts are blocked, never pages.
 */
class HostBlocker(context: Context, private val http: OkHttpClient, private val scope: CoroutineScope) {
    private val file = File(context.filesDir, "blocklist.txt")

    @Volatile
    private var hosts: Set<String> = emptySet()

    @Volatile
    var enabled: Boolean = true

    private val mutableState = MutableStateFlow(BlocklistState())
    val state: StateFlow<BlocklistState> = mutableState

    fun start() {
        scope.launch(Dispatchers.IO) {
            if (file.exists()) load()
            if (!file.exists() || System.currentTimeMillis() - file.lastModified() > MAX_AGE) update()
        }
    }

    /** Whether a request to [host] or a domain above it is blocked. */
    fun blocks(host: String?): Boolean {
        if (!enabled || host.isNullOrEmpty()) return false
        var candidate: String = host.lowercase()
        while (true) {
            if (candidate in hosts) return true
            val dot = candidate.indexOf('.')
            if (dot < 0 || dot == candidate.lastIndexOf('.')) return false
            candidate = candidate.substring(dot + 1)
        }
    }

    fun update() {
        scope.launch(Dispatchers.IO) {
            mutableState.value = mutableState.value.copy(updating = true, failed = false)
            try {
                http.newCall(Request.Builder().url(LIST_URL).build()).execute().use { response ->
                    if (!response.isSuccessful) throw java.io.IOException("the list answered ${response.code}")
                    val partial = File(file.path + ".partial")
                    response.body.byteStream().use { input -> partial.outputStream().use { input.copyTo(it) } }
                    partial.renameTo(file)
                }
                load()
            } catch (error: Exception) {
                Log.w("AtollBlocker", "the blocklist could not be updated: ${error.message}")
                mutableState.value = mutableState.value.copy(updating = false, failed = true)
            }
        }
    }

    private fun load() {
        val parsed = HashSet<String>(100_000)
        file.forEachLine { line ->
            val text = line.substringBefore('#').trim()
            if (text.isEmpty()) return@forEachLine
            val parts = text.split(Whitespace)
            if (parts.size >= 2 && (parts[0] == "0.0.0.0" || parts[0] == "127.0.0.1")) {
                val host = parts[1].lowercase()
                if (host != "localhost" && host != "0.0.0.0" && '.' in host) parsed += host
            }
        }
        hosts = parsed
        mutableState.value = BlocklistState(hosts = parsed.size, updatedAt = file.lastModified())
    }

    private companion object {
        const val LIST_URL = "https://raw.githubusercontent.com/StevenBlack/hosts/master/hosts"
        const val MAX_AGE = 7L * 24 * 60 * 60 * 1000
        val Whitespace = Regex("\\s+")
    }
}

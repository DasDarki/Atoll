package de.dasdarki.atoll

import android.content.Context
import androidx.core.content.edit

/** A search provider offered in the settings, the same list as on the desktop. */
data class SearchEngine(val name: String, val url: String)

val SearchEngines = listOf(
    SearchEngine("Google", "https://www.google.com/search?q={query}"),
    SearchEngine("DuckDuckGo", "https://duckduckgo.com/?q={query}"),
    SearchEngine("Bing", "https://www.bing.com/search?q={query}"),
    SearchEngine("Startpage", "https://www.startpage.com/do/search?q={query}"),
    SearchEngine("Ecosia", "https://www.ecosia.org/search?q={query}"),
    SearchEngine("Brave Search", "https://search.brave.com/search?q={query}"),
)

/** What the user chose and where they were, kept between runs. */
class Settings(context: Context) {
    private val preferences = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var searchUrl: String
        get() = preferences.getString("search_url", null)?.takeIf { "{query}" in it } ?: SearchEngines[0].url
        set(value) = preferences.edit { putString("search_url", value) }

    var syncServer: String
        get() = preferences.getString("sync_server", null) ?: BuildConfig.SYNC_SERVER
        set(value) = preferences.edit { putString("sync_server", value.trim().trimEnd('/')) }

    var workspace: Long
        get() = preferences.getLong("workspace", 0)
        set(value) = preferences.edit { putLong("workspace", value) }

    var syncMode: String
        get() = preferences.getString("sync_mode", null) ?: "read_write"
        set(value) = preferences.edit { putString("sync_mode", value) }

    /** The name the other devices see, empty for the model of the phone. */
    var syncDeviceName: String
        get() = preferences.getString("sync_device_name", null).orEmpty()
        set(value) = preferences.edit { putString("sync_device_name", value.trim()) }

    /** The id of this device for the sync server, made up once. */
    val syncDeviceId: String
        get() = preferences.getString("sync_device_id", null) ?: java.util.UUID.randomUUID().toString().also {
            preferences.edit(commit = true) { putString("sync_device_id", it) }
        }

    /** Whether ads and trackers are blocked by host. */
    var blockerEnabled: Boolean
        get() = preferences.getBoolean("blocker_enabled", true)
        set(value) = preferences.edit { putBoolean("blocker_enabled", value) }

    /** Keeps the content out of screenshots and the app switcher. */
    var protectContent: Boolean
        get() = preferences.getBoolean("protect_content", false)
        set(value) = preferences.edit { putBoolean("protect_content", value) }

    /** Asks for the fingerprint or the screen lock whenever Atoll comes back to the front. */
    var appLock: Boolean
        get() = preferences.getBoolean("app_lock", false)
        set(value) = preferences.edit { putBoolean("app_lock", value) }

    fun activeTab(workspace: Long): Long? =
        preferences.getLong("active_tab_$workspace", 0).takeIf { it != 0L }

    fun setActiveTab(workspace: Long, tab: Long?) = preferences.edit {
        if (tab == null) remove("active_tab_$workspace") else putLong("active_tab_$workspace", tab)
    }
}

package de.dasdarki.atoll.browser

import android.net.Uri
import java.net.URLEncoder

private val Scheme = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:")
private val HostLike = Regex("^[^\\s/?#]+\\.[a-zA-Z]{2,}(:\\d+)?([/?#].*)?$")
private val Local = Regex("^(localhost|\\d{1,3}(\\.\\d{1,3}){3}|\\[[0-9a-fA-F:]+])(:\\d+)?([/?#].*)?$")

/** What typing [text] into the address bar opens: an address, or a search with [searchUrl]. */
fun resolveAddress(text: String, searchUrl: String): String? {
    val input = text.trim()
    if (input.isEmpty()) return null
    if (' ' !in input) {
        if (Scheme.containsMatchIn(input) && !input.startsWith("localhost:")) {
            val scheme = input.substringBefore(':').lowercase()
            if (scheme in setOf("http", "https", "about", "data", "file", "view-source")) return input
        }
        if (Local.matches(input)) return "http://$input"
        if (HostLike.matches(input)) return "https://$input"
    }
    return searchUrl.replace("{query}", URLEncoder.encode(input, "UTF-8"))
}

/** The host of [url] without a leading `www.`, for showing it short. */
fun displayHost(url: String): String =
    Uri.parse(url).host?.removePrefix("www.") ?: url

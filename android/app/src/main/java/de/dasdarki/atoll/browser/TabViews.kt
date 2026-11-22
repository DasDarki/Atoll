package de.dasdarki.atoll.browser

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.MutableContextWrapper
import android.graphics.Bitmap
import android.net.Uri
import android.os.Message
import android.view.ViewGroup
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceResponse
import android.webkit.WebViewClient
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import java.io.ByteArrayInputStream

/** What the pages tell the app. Every call comes on the main thread. */
interface PageListener {
    fun onPage(tab: Long, url: String, title: String?)

    fun onProgress(tab: Long, progress: Int)

    fun onIcon(tab: Long, icon: Bitmap)

    /** A page wants to open [url] in a new tab, a link with `target=_blank` for example. */
    fun onOpenInNewTab(source: Long, url: String)

    /** The engine of a page was shut down, out of memory for example; the page is gone. */
    fun onPageLost(tab: Long)

    /** A page went to an address only another app can show; `true` when it was handled. */
    fun onForeignAddress(tab: Long, uri: Uri): Boolean

    fun onDownload(url: String, userAgent: String, contentDisposition: String, mimeType: String)

    fun onChooseFiles(callback: ValueCallback<Array<Uri>>, params: WebChromeClient.FileChooserParams): Boolean
}

/**
 * The engine instances of the tabs. Only the most recently used few keep a page; the others are
 * made anew from their address when they are shown again, like sleeping tabs on the desktop.
 */
class TabViews(context: Context, private val listener: PageListener, private val blocker: HostBlocker) {
    private val context = MutableContextWrapper(context.applicationContext)
    private val views = LinkedHashMap<Long, WebView>(16, 0.75f, true)
    private val lastInput = HashMap<Long, Long>()
    private val lastLoad = HashMap<Long, Long>()

    /** Lets dialogs and pickers of the pages appear over [activity]. */
    fun attach(activity: Activity) {
        context.baseContext = activity
    }

    fun detach() {
        context.baseContext = context.applicationContext
    }

    init {
        forgetPrivateProfile()
    }

    fun get(tab: Long): WebView? = views[tab]

    /** The tabs that have a page right now. */
    fun liveTabs(): Set<Long> = views.keys.toSet()

    /** Sends the page of [tab] to [url], noting when, so another device does not send it on at once. */
    fun load(tab: Long, url: String) {
        lastLoad[tab] = System.currentTimeMillis()
        obtain(tab, "").loadUrl(url)
    }

    /** Whether the user just did something in the page of [tab] or it was just sent somewhere. */
    fun busy(tab: Long): Boolean {
        val now = System.currentTimeMillis()
        return now - (lastInput[tab] ?: 0) < QUIET_INPUT || now - (lastLoad[tab] ?: 0) < QUIET_LOAD
    }

    /** Whether private tabs can have a profile of their own here; without it there are none. */
    val privateTabsSupported: Boolean
        get() = WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)

    /** The page of [tab], made and loading [url] when it has none. Private tabs have negative ids. */
    fun obtain(tab: Long, url: String): WebView {
        views[tab]?.let { return it }
        val view = create(tab, private = tab < 0)
        views[tab] = view
        if (url.isNotEmpty()) {
            lastLoad[tab] = System.currentTimeMillis()
            view.loadUrl(url)
        }
        trim(keep = tab)
        return view
    }

    fun close(tab: Long) {
        views.remove(tab)?.let { destroy(it, private = tab < 0) }
        lastInput.remove(tab)
        lastLoad.remove(tab)
        if (tab < 0 && views.keys.none { it < 0 }) forgetPrivateProfile()
    }

    /**
     * Throws away the cookies, storage and cache of every private tab, once none is open. The
     * profile itself can only be deleted while no page of this run used it, so it is emptied here
     * and deleted when Atoll starts or before the next private tab.
     */
    private fun forgetPrivateProfile() {
        if (!privateTabsSupported || views.keys.any { it < 0 }) return
        val store = ProfileStore.getInstance()
        if (PRIVATE_PROFILE !in store.allProfileNames) return
        if (runCatching { store.deleteProfile(PRIVATE_PROFILE) }.isSuccess) return
        store.getProfile(PRIVATE_PROFILE)?.let { profile ->
            profile.cookieManager.removeAllCookies(null)
            profile.webStorage.deleteAllData()
        }
    }

    fun closeAllExcept(keep: Set<Long>) {
        views.keys.filter { it !in keep }.forEach(::close)
    }

    private fun trim(keep: Long) {
        while (views.count { it.key > 0 } > MAX_LIVE) {
            val eldest = views.keys.firstOrNull { it != keep && it > 0 } ?: return
            close(eldest)
        }
    }

    private fun destroy(view: WebView, private: Boolean = false) {
        (view.parent as? ViewGroup)?.removeView(view)
        if (private) view.clearCache(true)
        view.stopLoading()
        view.destroy()
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun create(tab: Long, private: Boolean): WebView = WebView(context).apply {
        if (private) {
            forgetPrivateProfile()
            ProfileStore.getInstance().getOrCreateProfile(PRIVATE_PROFILE)
            WebViewCompat.setProfile(this, PRIVATE_PROFILE)
        }
        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.loadWithOverviewMode = true
        settings.useWideViewPort = true
        settings.builtInZoomControls = true
        settings.displayZoomControls = false
        settings.setSupportMultipleWindows(true)
        settings.javaScriptCanOpenWindowsAutomatically = false
        webViewClient = PageClient(tab)
        webChromeClient = ChromeClient(tab)
        setOnTouchListener { _, _ ->
            lastInput[tab] = System.currentTimeMillis()
            false
        }
        setDownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
            listener.onDownload(url, userAgent, contentDisposition, mimeType)
        }
    }

    private inner class PageClient(private val tab: Long) : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val uri = request.url
            return when (uri.scheme?.lowercase()) {
                "http", "https", "about", "data", "blob", "javascript" -> false
                else -> listener.onForeignAddress(tab, uri) || true
            }
        }

        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
            if (request.isForMainFrame || !blocker.blocks(request.url.host)) return null
            return WebResourceResponse("text/plain", "utf-8", 403, "Blocked", emptyMap(), ByteArrayInputStream(ByteArray(0)))
        }

        /** Without this the whole app would go down with the engine of one page. */
        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            if (views[tab] === view) {
                views.remove(tab)
                (view.parent as? ViewGroup)?.removeView(view)
                view.destroy()
                listener.onPageLost(tab)
            }
            return true
        }

        override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
            listener.onPage(tab, url, view.title)
        }

        override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
            listener.onPage(tab, url, view.title)
        }

        override fun onPageFinished(view: WebView, url: String) {
            listener.onPage(tab, url, view.title)
        }
    }

    private inner class ChromeClient(private val tab: Long) : WebChromeClient() {
        override fun onProgressChanged(view: WebView, newProgress: Int) {
            listener.onProgress(tab, newProgress)
        }

        override fun onReceivedTitle(view: WebView, title: String?) {
            view.url?.let { listener.onPage(tab, it, title) }
        }

        override fun onReceivedIcon(view: WebView, icon: Bitmap) {
            listener.onIcon(tab, icon)
        }

        /** The new window is never shown: it only learns where the page wanted to go. */
        override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message): Boolean {
            if (!isUserGesture) return false
            val catcher = WebView(context)
            catcher.webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    listener.onOpenInNewTab(tab, request.url.toString())
                    view.destroy()
                    return true
                }
            }
            (resultMsg.obj as WebView.WebViewTransport).webView = catcher
            resultMsg.sendToTarget()
            return true
        }

        override fun onShowFileChooser(
            webView: WebView,
            filePathCallback: ValueCallback<Array<Uri>>,
            fileChooserParams: FileChooserParams,
        ): Boolean = listener.onChooseFiles(filePathCallback, fileChooserParams)

        override fun getDefaultVideoPoster(): Bitmap? = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
    }

    private companion object {
        const val MAX_LIVE = 5
        const val PRIVATE_PROFILE = "private"
        const val QUIET_INPUT = 10_000L
        const val QUIET_LOAD = 30_000L
    }
}

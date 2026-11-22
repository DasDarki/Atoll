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
import android.webkit.WebViewClient

/** What the pages tell the app. Every call comes on the main thread. */
interface PageListener {
    fun onPage(tab: Long, url: String, title: String?)

    fun onProgress(tab: Long, progress: Int)

    fun onIcon(tab: Long, icon: Bitmap)

    /** A page wants to open [url] in a new tab, a link with `target=_blank` for example. */
    fun onOpenInNewTab(source: Long, url: String)

    /** A page went to an address only another app can show; `true` when it was handled. */
    fun onForeignAddress(tab: Long, uri: Uri): Boolean

    fun onDownload(url: String, userAgent: String, contentDisposition: String, mimeType: String)

    fun onChooseFiles(callback: ValueCallback<Array<Uri>>, params: WebChromeClient.FileChooserParams): Boolean
}

/**
 * The engine instances of the tabs. Only the most recently used few keep a page; the others are
 * made anew from their address when they are shown again, like sleeping tabs on the desktop.
 */
class TabViews(context: Context, private val listener: PageListener) {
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

    /** The page of [tab], made and loading [url] when it has none. */
    fun obtain(tab: Long, url: String): WebView {
        views[tab]?.let { return it }
        val view = create(tab)
        views[tab] = view
        if (url.isNotEmpty()) {
            lastLoad[tab] = System.currentTimeMillis()
            view.loadUrl(url)
        }
        trim(keep = tab)
        return view
    }

    fun close(tab: Long) {
        views.remove(tab)?.let(::destroy)
        lastInput.remove(tab)
        lastLoad.remove(tab)
    }

    fun closeAllExcept(keep: Set<Long>) {
        views.keys.filter { it !in keep }.forEach(::close)
    }

    private fun trim(keep: Long) {
        while (views.size > MAX_LIVE) {
            val eldest = views.keys.firstOrNull { it != keep } ?: return
            close(eldest)
        }
    }

    private fun destroy(view: WebView) {
        (view.parent as? ViewGroup)?.removeView(view)
        view.stopLoading()
        view.destroy()
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun create(tab: Long): WebView = WebView(context).apply {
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
        const val QUIET_INPUT = 10_000L
        const val QUIET_LOAD = 30_000L
    }
}

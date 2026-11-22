package de.dasdarki.atoll.ui

import android.app.Application
import android.app.DownloadManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Environment
import android.webkit.CookieManager
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.widget.Toast
import androidx.compose.runtime.mutableStateMapOf
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import de.dasdarki.atoll.AtollApplication
import de.dasdarki.atoll.R
import de.dasdarki.atoll.browser.PageListener
import de.dasdarki.atoll.browser.TabViews
import de.dasdarki.atoll.browser.resolveAddress
import de.dasdarki.atoll.data.ArchivedIslandEntity
import de.dasdarki.atoll.data.ArchivedTabEntity
import de.dasdarki.atoll.data.ArchivedWorkspaceEntity
import de.dasdarki.atoll.data.IslandEntity
import de.dasdarki.atoll.data.TabEntity
import de.dasdarki.atoll.data.WorkspaceEntity
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** An island with its tabs, in order. */
data class IslandGroup(val island: IslandEntity, val tabs: List<TabEntity>)

/** What the toolbar shows about the page in front. */
data class PageState(
    val url: String = "",
    val title: String? = null,
    val progress: Int = 100,
    val canGoBack: Boolean = false,
    val canGoForward: Boolean = false,
    val isPrivate: Boolean = false,
)

enum class Screen { Browser, Tabs, Settings, Archive, Search }

/** A private tab: it lives only in memory and in a profile of its own, and never reaches the database. */
data class PrivateTab(val id: Long, val url: String = "", val title: String? = null)

/** An archived island with its tabs, for the archive screen. */
data class ArchivedIslandGroup(val island: ArchivedIslandEntity, val tabs: List<ArchivedTabEntity>)

/** An archived workspace with its islands. */
data class ArchivedWorkspaceGroup(val workspace: ArchivedWorkspaceEntity, val islands: List<ArchivedIslandGroup>)

/** What the quick search found. */
data class SearchResults(
    val tabs: List<TabEntity> = emptyList(),
    val privateTabs: List<PrivateTab> = emptyList(),
    val archived: List<ArchivedTabEntity> = emptyList(),
)

/** The browser of the app: workspaces, islands and tabs from the database and the live pages. */
@OptIn(ExperimentalCoroutinesApi::class)
class BrowserModel(application: Application) : AndroidViewModel(application), PageListener {
    private val app = application as AtollApplication
    private val store = app.store
    private val settings = app.settings
    val account = app.account
    val sync = app.sync
    val blocker = app.blocker

    private val mutableProtectContent = MutableStateFlow(settings.protectContent)

    /** Whether the content stays out of screenshots and the app switcher. */
    val protectContent: StateFlow<Boolean> = mutableProtectContent

    private val mutableAppLock = MutableStateFlow(settings.appLock)

    /** Whether Atoll asks for the fingerprint or screen lock when it comes back to the front. */
    val appLock: StateFlow<Boolean> = mutableAppLock

    fun setProtectContent(protect: Boolean) {
        settings.protectContent = protect
        mutableProtectContent.value = protect
    }

    fun setAppLock(lock: Boolean) {
        settings.appLock = lock
        mutableAppLock.value = lock
    }

    fun setBlockerEnabled(enabled: Boolean) {
        settings.blockerEnabled = enabled
        blocker.enabled = enabled
    }

    fun blockerEnabled(): Boolean = settings.blockerEnabled

    val views = TabViews(application, this, app.blocker)

    private val mutablePrivateTabs = MutableStateFlow<List<PrivateTab>>(emptyList())
    val privateTabs: StateFlow<List<PrivateTab>> = mutablePrivateTabs
    private var nextPrivateId = -1L

    private val archiveQuery = MutableStateFlow("")

    /** The archive, filtered by what was typed into its search field. */
    val archive: StateFlow<List<ArchivedWorkspaceGroup>> = combine(
        store.observeArchivedWorkspaces(),
        store.observeArchivedIslands(),
        store.observeArchivedTabs(),
        archiveQuery,
    ) { workspaces, islands, tabs, query ->
        val wanted = tabs.filter { tab ->
            query.isBlank() || tab.url.contains(query, ignoreCase = true) || tab.title?.contains(query, ignoreCase = true) == true
        }.groupBy { it.archivedIslandId }
        workspaces.mapNotNull { workspace ->
            val groups = islands.filter { it.archivedWorkspaceId == workspace.id }
                .mapNotNull { island -> wanted[island.id]?.let { ArchivedIslandGroup(island, it) } }
            groups.takeIf { it.isNotEmpty() }?.let { ArchivedWorkspaceGroup(workspace, it) }
        }
    }.stateIn(viewModelScope, SharingStarted.Lazily, emptyList())

    private val mutableSearch = MutableStateFlow(SearchResults())
    val searchResults: StateFlow<SearchResults> = mutableSearch
    private var searchJob: kotlinx.coroutines.Job? = null

    private val mutableWorkspace = MutableStateFlow(0L)
    val workspace: StateFlow<Long> = mutableWorkspace

    val workspaces: StateFlow<List<WorkspaceEntity>> =
        store.observeWorkspaces().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val islands: StateFlow<List<IslandGroup>> = mutableWorkspace
        .flatMapLatest { workspace ->
            combine(store.observeIslands(workspace), store.observeTabs(workspace)) { islands, tabs ->
                val byIsland = tabs.groupBy { it.islandId }
                islands.map { IslandGroup(it, byIsland[it.id].orEmpty()) }
            }
        }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val mutableActiveTab = MutableStateFlow<Long?>(null)
    val activeTab: StateFlow<Long?> = mutableActiveTab

    private val mutablePage = MutableStateFlow(PageState())
    val page: StateFlow<PageState> = mutablePage

    private val mutableScreen = MutableStateFlow(Screen.Browser)
    val screen: StateFlow<Screen> = mutableScreen

    /** The favicons the live pages reported, by tab. */
    val icons = mutableStateMapOf<Long, Bitmap>()

    private val focusRequests = Channel<Unit>(Channel.CONFLATED)

    /** Asks the address bar to take the keyboard, after a new empty tab was opened. */
    val addressFocus = focusRequests.receiveAsFlow()

    private val fileRequests = Channel<Pair<ValueCallback<Array<Uri>>, WebChromeClient.FileChooserParams>>(Channel.CONFLATED)

    /** Pages asking for files to upload; the activity answers them with a picker. */
    val fileChooser = fileRequests.receiveAsFlow()

    private val externalRequests = Channel<Intent>(Channel.BUFFERED)

    /** Addresses only another app can open. */
    val external = externalRequests.receiveAsFlow()

    init {
        viewModelScope.launch {
            val first = store.ensureWorkspace(text(R.string.default_workspace))
            val saved = settings.workspace
            showWorkspace(store.allWorkspaces().firstOrNull { it.id == saved }?.id ?: first.id)
        }
        viewModelScope.launch { sync.applied.collect { follow(it) } }
    }

    fun searchUrl(): String = settings.searchUrl

    fun setSearchUrl(url: String) {
        settings.searchUrl = url
    }

    fun syncServer(): String = settings.syncServer

    fun setSyncServer(address: String) {
        settings.syncServer = address
    }

    fun show(screen: Screen) {
        mutableScreen.value = screen
        if (screen == Screen.Settings) {
            sync.recheckKey()
            sync.refreshDevices()
        }
    }

    private val mutableChoosing = MutableStateFlow(true)

    /** Whether the dialog of the first connection is shown while a choice is pending. */
    val choosing: StateFlow<Boolean> = mutableChoosing

    fun chooseSync() {
        mutableChoosing.value = true
    }

    fun dismissSyncChoice() {
        mutableChoosing.value = false
    }

    fun linkSync(choice: de.dasdarki.atoll.sync.Choice) {
        sync.link(choice)
        mutableChoosing.value = true
    }

    /** Opens what was typed into the address bar in the tab in front, or in a new one. */
    fun navigate(text: String) {
        val url = resolveAddress(text, settings.searchUrl) ?: return
        val tab = mutableActiveTab.value
        if (tab == null) {
            openInNewTab(url)
            return
        }
        viewModelScope.launch {
            if (tab < 0) {
                updatePrivate(tab, url, null)
            } else {
                val record = store.tab(tab) ?: return@launch
                store.setPage(tab, url, record.title.takeIf { !record.isBlank })
            }
            views.load(tab, url)
            refreshPage()
        }
    }

    fun setArchiveQuery(query: String) {
        archiveQuery.value = query
    }

    /** Looks through the tabs of every workspace, the private ones and the archive. */
    fun search(query: String) {
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            val text = query.trim()
            mutableSearch.value = if (text.isEmpty()) {
                SearchResults()
            } else {
                SearchResults(
                    tabs = store.searchTabs(text, SEARCH_LIMIT),
                    privateTabs = mutablePrivateTabs.value.filter {
                        it.url.contains(text, ignoreCase = true) || it.title?.contains(text, ignoreCase = true) == true
                    },
                    archived = store.searchArchive(text, SEARCH_LIMIT),
                )
            }
        }
    }

    /** Opens an empty private tab and lets the address bar take the keyboard. */
    fun newPrivateTab() {
        val tab = PrivateTab(nextPrivateId--)
        mutablePrivateTabs.value += tab
        viewModelScope.launch {
            select(tab.id)
            mutableScreen.value = Screen.Browser
            focusRequests.trySend(Unit)
        }
    }

    /** Moves a tab into the archive; the one in front hands over to the nearest that stays. */
    fun archiveTab(tab: Long) {
        viewModelScope.launch {
            val successor = if (mutableActiveTab.value == tab) successorOf(tab) else mutableActiveTab.value
            views.close(tab)
            icons.remove(tab)
            store.archiveTabs(listOf(tab))
            if (mutableActiveTab.value == tab) select(successor)
        }
    }

    fun archiveIsland(island: Long) {
        viewModelScope.launch {
            val group = islands.value.firstOrNull { it.island.id == island } ?: return@launch
            val closesActive = group.tabs.any { it.id == mutableActiveTab.value }
            group.tabs.forEach { views.close(it.id) }
            store.archiveIsland(island)
            if (closesActive) select(store.tabsIn(mutableWorkspace.value).firstOrNull()?.id)
        }
    }

    /** Brings an archived tab back and shows it. */
    fun restoreArchivedTab(id: Long) {
        viewModelScope.launch {
            store.restoreArchivedTab(id)?.let { selectTab(it) }
        }
    }

    fun restoreArchivedIsland(id: Long) {
        viewModelScope.launch { store.restoreArchivedIsland(id) }
    }

    fun restoreArchivedWorkspace(id: Long) {
        viewModelScope.launch { store.restoreArchivedWorkspace(id) }
    }

    fun deleteArchivedTab(id: Long) {
        viewModelScope.launch { store.deleteArchivedTab(id) }
    }

    fun deleteArchivedIsland(id: Long) {
        viewModelScope.launch { store.deleteArchivedIsland(id) }
    }

    fun deleteArchivedWorkspace(id: Long) {
        viewModelScope.launch { store.deleteArchivedWorkspace(id) }
    }

    /** Opens an empty tab after the one in front and lets the address bar take the keyboard. */
    fun newTab() {
        viewModelScope.launch {
            val after = mutableActiveTab.value?.takeIf { it > 0 }
            val tab = store.newTab(mutableWorkspace.value, after, "", text(R.string.default_island))
            select(tab)
            mutableScreen.value = Screen.Browser
            focusRequests.trySend(Unit)
        }
    }

    /** Opens [url] in a new tab in front, as for a link from another app. */
    fun openInNewTab(url: String, after: Long? = mutableActiveTab.value) {
        if (after != null && after < 0) {
            val tab = PrivateTab(nextPrivateId--, url)
            mutablePrivateTabs.value += tab
            viewModelScope.launch {
                select(tab.id)
                mutableScreen.value = Screen.Browser
            }
            return
        }
        viewModelScope.launch {
            val tab = store.newTab(mutableWorkspace.value, after, url, text(R.string.default_island))
            select(tab)
            mutableScreen.value = Screen.Browser
        }
    }

    fun selectTab(tab: Long) {
        viewModelScope.launch {
            if (tab < 0) {
                select(tab)
                mutableScreen.value = Screen.Browser
                return@launch
            }
            val workspace = store.workspaceOfTab(tab) ?: return@launch
            if (workspace != mutableWorkspace.value) {
                settings.setActiveTab(workspace, tab)
                showWorkspace(workspace)
            } else {
                select(tab)
            }
            mutableScreen.value = Screen.Browser
        }
    }

    fun closeTab(tab: Long) {
        if (tab < 0) {
            closePrivateTab(tab)
            return
        }
        viewModelScope.launch {
            val successor = if (mutableActiveTab.value == tab) successorOf(tab) else mutableActiveTab.value
            views.close(tab)
            icons.remove(tab)
            store.closeTab(tab)
            if (mutableActiveTab.value == tab) select(successor)
        }
    }

    fun moveTab(tab: Long, island: Long) {
        viewModelScope.launch { store.moveTab(tab, island) }
    }

    fun switchWorkspace(workspace: Long) {
        viewModelScope.launch { showWorkspace(workspace) }
    }

    fun createWorkspace(name: String) {
        viewModelScope.launch { showWorkspace(store.createWorkspace(name)) }
    }

    fun renameWorkspace(workspace: Long, name: String) {
        viewModelScope.launch { store.renameWorkspace(workspace, name) }
    }

    fun deleteWorkspace(workspace: Long) {
        viewModelScope.launch {
            val tabs = store.tabsIn(workspace).map { it.id }
            if (!store.deleteWorkspace(workspace)) return@launch
            tabs.forEach(views::close)
            if (workspace == mutableWorkspace.value) {
                showWorkspace(workspaces.value.first { it.id != workspace }.id)
            }
        }
    }

    fun createIsland(name: String) {
        viewModelScope.launch { store.createIsland(mutableWorkspace.value, name) }
    }

    fun renameIsland(island: Long, name: String) {
        viewModelScope.launch { store.renameIsland(island, name) }
    }

    fun setIslandColor(island: Long, color: Int) {
        viewModelScope.launch { store.setIslandColor(island, color) }
    }

    fun toggleIsland(island: IslandEntity) {
        viewModelScope.launch { store.setIslandCollapsed(island.id, !island.collapsed) }
    }

    fun newTabInIsland(island: Long) {
        viewModelScope.launch {
            select(store.newTabAtEnd(island, ""))
            mutableScreen.value = Screen.Browser
            focusRequests.trySend(Unit)
        }
    }

    /** Closes an island with all its tabs. */
    fun deleteIsland(island: Long) {
        viewModelScope.launch {
            val group = islands.value.firstOrNull { it.island.id == island } ?: return@launch
            val active = mutableActiveTab.value
            val closesActive = group.tabs.any { it.id == active }
            group.tabs.forEach { views.close(it.id) }
            store.deleteIsland(island)
            if (closesActive) select(store.tabsIn(mutableWorkspace.value).firstOrNull()?.id)
        }
    }

    fun goBack(): Boolean {
        val view = mutableActiveTab.value?.let(views::get) ?: return false
        if (!view.canGoBack()) return false
        view.goBack()
        return true
    }

    fun goForward() {
        mutableActiveTab.value?.let(views::get)?.takeIf { it.canGoForward() }?.goForward()
    }

    fun reload() {
        val view = mutableActiveTab.value?.let(views::get) ?: return
        if (mutablePage.value.progress < 100) view.stopLoading() else view.reload()
    }

    /** Lets the screen follow what another device changed. */
    private suspend fun follow(applied: de.dasdarki.atoll.sync.Applied) {
        val workspace = mutableWorkspace.value
        if (workspace in applied.removedWorkspaces || store.allWorkspaces().none { it.id == workspace }) {
            showWorkspace(store.ensureWorkspace(text(R.string.default_workspace)).id)
            return
        }
        for (tab in views.liveTabs().filter { it > 0 }) {
            if (store.tab(tab) == null) {
                views.close(tab)
                icons.remove(tab)
            }
        }
        val active = mutableActiveTab.value
        if (active != null && active > 0 && store.tab(active) == null) {
            select(store.tabsIn(workspace).firstOrNull()?.id)
            return
        }
        for (tab in applied.movedTabs) {
            val view = views.get(tab) ?: continue
            val record = store.tab(tab) ?: continue
            if (record.url.isEmpty() || view.url == record.url || views.busy(tab)) continue
            views.load(tab, record.url)
        }
        refreshPage()
    }

    private suspend fun showWorkspace(workspace: Long) {
        mutableWorkspace.value = workspace
        settings.workspace = workspace
        val tabs = store.tabsIn(workspace)
        val remembered = settings.activeTab(workspace)?.takeIf { id -> tabs.any { it.id == id } }
        select(remembered ?: tabs.firstOrNull()?.id)
    }

    private fun closePrivateTab(tab: Long) {
        val remaining = mutablePrivateTabs.value.filter { it.id != tab }
        mutablePrivateTabs.value = remaining
        views.close(tab)
        icons.remove(tab)
        if (mutableActiveTab.value == tab) {
            viewModelScope.launch {
                val workspace = mutableWorkspace.value
                val next = remaining.lastOrNull()?.id
                    ?: settings.activeTab(workspace)?.takeIf { store.tab(it) != null }
                    ?: store.tabsIn(workspace).firstOrNull()?.id
                select(next)
            }
        }
    }

    private fun updatePrivate(tab: Long, url: String, title: String?) {
        mutablePrivateTabs.value = mutablePrivateTabs.value.map {
            if (it.id == tab) it.copy(url = url, title = title ?: it.title.takeIf { _ -> it.url == url }) else it
        }
    }

    private suspend fun select(tab: Long?) {
        mutableActiveTab.value = tab
        if (tab != null && tab < 0) {
            views.obtain(tab, mutablePrivateTabs.value.firstOrNull { it.id == tab }?.url.orEmpty())
            refreshPage()
            return
        }
        settings.setActiveTab(mutableWorkspace.value, tab)
        if (tab != null) {
            val record = store.tab(tab)
            if (record != null) views.obtain(tab, record.url)
            store.touchTab(tab)
        }
        refreshPage()
    }

    private suspend fun successorOf(tab: Long): Long? {
        val tabs = store.tabsIn(mutableWorkspace.value)
        val index = tabs.indexOfFirst { it.id == tab }
        if (index < 0) return null
        val island = tabs[index].islandId
        return tabs.getOrNull(index + 1)?.takeIf { it.islandId == island }?.id
            ?: tabs.getOrNull(index - 1)?.id
            ?: tabs.getOrNull(index + 1)?.id
    }

    private suspend fun refreshPage() {
        val tab = mutableActiveTab.value
        val view = tab?.let(views::get)
        val record = tab?.takeIf { it > 0 }?.let { store.tab(it) }
        val private = tab?.takeIf { it < 0 }?.let { id -> mutablePrivateTabs.value.firstOrNull { it.id == id } }
        mutablePage.value = PageState(
            url = view?.url ?: record?.url ?: private?.url.orEmpty(),
            title = view?.title ?: record?.title ?: private?.title,
            isPrivate = private != null,
            progress = view?.progress ?: 100,
            canGoBack = view?.canGoBack() == true,
            canGoForward = view?.canGoForward() == true,
        )
    }

    override fun onPage(tab: Long, url: String, title: String?) {
        if (tab < 0) {
            updatePrivate(tab, url, title?.takeIf { it.isNotBlank() && it != url })
            if (tab == mutableActiveTab.value) viewModelScope.launch { refreshPage() }
            return
        }
        viewModelScope.launch {
            store.setPage(tab, url, title?.takeIf { it.isNotBlank() && it != url })
            if (tab == mutableActiveTab.value) refreshPage()
        }
    }

    /** Makes the page anew from its address when the one in front lost its engine. */
    override fun onPageLost(tab: Long) {
        if (tab != mutableActiveTab.value) return
        viewModelScope.launch { select(tab) }
    }

    override fun onProgress(tab: Long, progress: Int) {
        if (tab == mutableActiveTab.value) mutablePage.value = mutablePage.value.copy(progress = progress)
    }

    override fun onIcon(tab: Long, icon: Bitmap) {
        icons[tab] = icon
    }

    override fun onOpenInNewTab(source: Long, url: String) {
        openInNewTab(url, after = source)
    }

    override fun onForeignAddress(tab: Long, uri: Uri): Boolean {
        if (account.handleRedirect(uri)) {
            mutableScreen.value = Screen.Settings
            return true
        }
        val intent = if (uri.scheme == "intent") {
            runCatching { Intent.parseUri(uri.toString(), Intent.URI_INTENT_SCHEME) }.getOrNull() ?: return true
        } else {
            Intent(Intent.ACTION_VIEW, uri)
        }
        intent.addCategory(Intent.CATEGORY_BROWSABLE)
        intent.component = null
        intent.selector = null
        externalRequests.trySend(intent)
        return true
    }

    override fun onDownload(url: String, userAgent: String, contentDisposition: String, mimeType: String) {
        val name = URLUtil.guessFileName(url, contentDisposition, mimeType)
        val request = DownloadManager.Request(Uri.parse(url))
            .setMimeType(mimeType)
            .addRequestHeader("User-Agent", userAgent)
            .setTitle(name)
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name)
        CookieManager.getInstance().getCookie(url)?.let { request.addRequestHeader("Cookie", it) }
        try {
            app.getSystemService(DownloadManager::class.java).enqueue(request)
            Toast.makeText(app, app.getString(R.string.download_started, name), Toast.LENGTH_SHORT).show()
        } catch (error: IllegalArgumentException) {
            Toast.makeText(app, app.getString(R.string.download_failed), Toast.LENGTH_SHORT).show()
        }
    }

    override fun onChooseFiles(
        callback: ValueCallback<Array<Uri>>,
        params: WebChromeClient.FileChooserParams,
    ): Boolean = fileRequests.trySend(callback to params).isSuccess

    fun openExternally(intent: Intent, launch: (Intent) -> Unit) {
        try {
            launch(intent)
        } catch (error: ActivityNotFoundException) {
            val fallback = intent.getStringExtra("browser_fallback_url")
            if (fallback != null) navigate(fallback)
        }
    }

    override fun onCleared() {
        views.closeAllExcept(emptySet())
    }

    private fun text(id: Int): String = app.getString(id)

    private companion object {
        const val SEARCH_LIMIT = 40
    }
}

package de.dasdarki.atoll

import android.app.SearchManager
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.lifecycleScope
import de.dasdarki.atoll.browser.resolveAddress
import de.dasdarki.atoll.ui.AtollColors
import de.dasdarki.atoll.ui.AtollTheme
import de.dasdarki.atoll.ui.BrowserModel
import de.dasdarki.atoll.ui.BrowserScreen
import de.dasdarki.atoll.ui.Screen
import de.dasdarki.atoll.ui.SettingsScreen
import de.dasdarki.atoll.ui.SyncChoiceDialog
import de.dasdarki.atoll.ui.TabsScreen
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val model: BrowserModel by viewModels()
    private var pendingFiles: ValueCallback<Array<Uri>>? = null

    private val filePicker = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        pendingFiles?.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(result.resultCode, result.data))
        pendingFiles = null
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        model.views.attach(this)
        lifecycleScope.launch { model.fileChooser.collect { (callback, params) -> chooseFiles(callback, params) } }
        lifecycleScope.launch { model.external.collect { intent -> model.openExternally(intent, ::startActivity) } }
        setContent {
            AtollTheme {
                val screen by model.screen.collectAsState()
                Surface(color = AtollColors.Chrome, contentColor = AtollColors.Text) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .systemBarsPadding()
                            .imePadding(),
                    ) {
                        when (screen) {
                            Screen.Browser -> BrowserScreen(model)
                            Screen.Tabs -> TabsScreen(model)
                            Screen.Settings -> SettingsScreen(model)
                        }
                    }
                }
                val syncStatus by model.sync.status.collectAsState()
                val choosing by model.choosing.collectAsState()
                syncStatus.choice?.takeIf { choosing }?.let { choice ->
                    SyncChoiceDialog(choice, onDismiss = model::dismissSyncChoice, onChoose = model::linkSync)
                }
                BackHandler(enabled = screen != Screen.Browser) { model.show(Screen.Browser) }
                BackHandler(enabled = screen == Screen.Browser) {
                    if (!model.goBack()) moveTaskToBack(true)
                }
                LaunchedEffect(Unit) {
                    if (savedInstanceState == null) handle(intent)
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    override fun onDestroy() {
        model.views.detach()
        super.onDestroy()
    }

    private fun handle(intent: Intent?) {
        intent ?: return
        val data = intent.data
        when (intent.action) {
            Intent.ACTION_VIEW -> if (data != null) {
                if (model.account.handleRedirect(data)) {
                    model.show(Screen.Settings)
                } else if (data.scheme == "http" || data.scheme == "https") {
                    model.openInNewTab(data.toString())
                }
            }
            Intent.ACTION_WEB_SEARCH -> intent.getStringExtra(SearchManager.QUERY)?.let(::openText)
            Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)?.let(::openText)
        }
    }

    private fun openText(text: String) {
        resolveAddress(text, model.searchUrl())?.let(model::openInNewTab)
    }

    private fun chooseFiles(callback: ValueCallback<Array<Uri>>, params: WebChromeClient.FileChooserParams) {
        pendingFiles?.onReceiveValue(null)
        pendingFiles = callback
        try {
            filePicker.launch(params.createIntent())
        } catch (error: Exception) {
            pendingFiles = null
            callback.onReceiveValue(null)
        }
    }
}

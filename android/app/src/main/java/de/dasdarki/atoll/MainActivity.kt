package de.dasdarki.atoll

import android.app.SearchManager
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import androidx.fragment.app.FragmentActivity
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import android.os.Build
import android.view.WindowManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import de.dasdarki.atoll.ui.ArchiveScreen
import de.dasdarki.atoll.ui.SearchScreen
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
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
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

class MainActivity : FragmentActivity() {
    private val model: BrowserModel by viewModels()
    private var pendingFiles: ValueCallback<Array<Uri>>? = null

    /** Whether the content hides behind the lock until the user proves it is them. */
    private val locked = mutableStateOf(false)

    private val filePicker = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        pendingFiles?.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(result.resultCode, result.data))
        pendingFiles = null
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        model.views.attach(this)
        locked.value = model.appLock.value
        lifecycleScope.launch {
            combine(model.protectContent, model.appLock) { protect, lock -> protect || lock }.collect { secure ->
                if (secure) {
                    window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                }
            }
        }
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
                            Screen.Settings -> SettingsScreen(model, canLock()) {
                                authenticate { model.setAppLock(true) }
                            }
                            Screen.Archive -> ArchiveScreen(model)
                            Screen.Search -> SearchScreen(model)
                        }
                        if (locked.value) LockScreen()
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

    override fun onStart() {
        super.onStart()
        if (locked.value) authenticate { locked.value = false }
    }

    override fun onStop() {
        super.onStop()
        if (model.appLock.value && !isChangingConfigurations) locked.value = true
    }

    @androidx.compose.runtime.Composable
    private fun LockScreen() {
        Column(
            Modifier.fillMaxSize().background(AtollColors.Background),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Icon(Icons.Filled.Lock, contentDescription = null, tint = AtollColors.TextMuted, modifier = Modifier.size(48.dp))
            Spacer(Modifier.height(16.dp))
            Button(onClick = { authenticate { locked.value = false } }) { Text(stringResource(R.string.unlock_app)) }
        }
    }

    private fun authenticators(): Int = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL
    } else {
        BiometricManager.Authenticators.BIOMETRIC_WEAK
    }

    /** Whether the device has a fingerprint or screen lock the app lock can ask for. */
    private fun canLock(): Boolean =
        BiometricManager.from(this).canAuthenticate(authenticators()) == BiometricManager.BIOMETRIC_SUCCESS

    private fun authenticate(onSuccess: () -> Unit) {
        if (!canLock()) {
            onSuccess()
            return
        }
        val prompt = BiometricPrompt(
            this,
            ContextCompat.getMainExecutor(this),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = onSuccess()
            },
        )
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle(getString(R.string.unlock_app_title))
            .setAllowedAuthenticators(authenticators())
            .apply { if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) setNegativeButtonText(getString(R.string.cancel)) }
            .build()
        prompt.authenticate(info)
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

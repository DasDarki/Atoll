package de.dasdarki.atoll.ui

import android.content.Intent
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import de.dasdarki.atoll.R
import de.dasdarki.atoll.browser.displayHost

@Composable
fun BrowserScreen(model: BrowserModel) {
    val page by model.page.collectAsState()
    val activeTab by model.activeTab.collectAsState()
    val islands by model.islands.collectAsState()
    val tabCount = islands.sumOf { it.tabs.size }
    val blank = page.url.isEmpty()

    Column(Modifier.fillMaxSize().background(AtollColors.Background)) {
        AddressBar(model, page)
        if (page.progress < 100 && !blank) {
            LinearProgressIndicator(
                progress = { page.progress / 100f },
                modifier = Modifier.fillMaxWidth().height(2.dp),
                color = AtollColors.Accent,
                trackColor = AtollColors.Chrome,
            )
        } else {
            Spacer(Modifier.height(2.dp))
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            val tab = activeTab
            if (tab == null || blank) {
                StartPage()
            } else {
                key(tab) {
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { context -> FrameLayout(context) },
                        update = { frame ->
                            val view = model.views.get(tab) ?: return@AndroidView
                            if (view.parent !== frame) {
                                (view.parent as? ViewGroup)?.removeView(view)
                                frame.removeAllViews()
                                frame.addView(view)
                            }
                        },
                        onRelease = { frame -> frame.removeAllViews() },
                    )
                }
            }
        }
        BottomBar(model, page, tabCount)
    }
}

@Composable
private fun AddressBar(model: BrowserModel, page: PageState) {
    val focusManager = LocalFocusManager.current
    val focus = remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }
    var value by remember { mutableStateOf(TextFieldValue("")) }
    var startEmpty by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        model.addressFocus.collect {
            startEmpty = true
            value = TextFieldValue("")
            focus.requestFocus()
        }
    }

    Row(
        Modifier
            .fillMaxWidth()
            .background(AtollColors.Chrome)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier
                .weight(1f)
                .height(42.dp)
                .background(AtollColors.Surface, RoundedCornerShape(21.dp))
                .border(1.dp, if (focused) AtollColors.Accent else AtollColors.Border, RoundedCornerShape(21.dp))
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val icon = when {
                page.isPrivate -> Icons.Filled.VisibilityOff
                focused || page.url.isEmpty() -> Icons.Filled.Search
                page.url.startsWith("https://") -> Icons.Filled.Lock
                else -> Icons.Filled.Public
            }
            Icon(
                icon,
                contentDescription = null,
                tint = if (page.isPrivate) AtollColors.AccentCyan else AtollColors.TextMuted,
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.size(10.dp))
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (focused && value.text.isEmpty()) {
                    Text(stringResource(R.string.address_hint), color = AtollColors.TextFaint, fontSize = 15.sp, maxLines = 1)
                }
                BasicTextField(
                    value = value,
                    onValueChange = { if (focused) value = it },
                    singleLine = true,
                    textStyle = TextStyle(color = AtollColors.Text, fontSize = 15.sp),
                    cursorBrush = SolidColor(AtollColors.Accent),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = {
                        model.navigate(value.text)
                        focusManager.clearFocus()
                    }),
                    modifier = Modifier
                        .fillMaxWidth()
                        .alpha(if (focused) 1f else 0f)
                        .focusRequester(focus)
                        .onFocusChanged { state ->
                            if (state.isFocused && !focused) {
                                value = if (startEmpty) TextFieldValue("") else TextFieldValue(page.url, TextRange(0, page.url.length))
                            }
                            if (!state.isFocused) startEmpty = false
                            focused = state.isFocused
                        },
                )
                if (!focused) {
                    Text(
                        if (page.url.isEmpty()) stringResource(R.string.address_hint) else displayHost(page.url),
                        color = if (page.url.isEmpty()) AtollColors.TextFaint else AtollColors.Text,
                        fontSize = 15.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(interactionSource = null, indication = null) {
                                value = TextFieldValue(page.url, TextRange(0, page.url.length))
                                focus.requestFocus()
                            },
                    )
                }
            }
            if (focused && value.text.isNotEmpty()) {
                IconButton(onClick = { value = TextFieldValue("") }, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Filled.Close, stringResource(R.string.clear), tint = AtollColors.TextMuted)
                }
            }
        }
        if (!focused && page.url.isNotEmpty()) {
            IconButton(onClick = model::reload) {
                Icon(
                    if (page.progress < 100) Icons.Filled.Close else Icons.Filled.Refresh,
                    stringResource(if (page.progress < 100) R.string.stop else R.string.reload),
                    tint = AtollColors.TextMuted,
                )
            }
        }
    }
}

@Composable
private fun BottomBar(model: BrowserModel, page: PageState, tabCount: Int) {
    val context = LocalContext.current
    var menu by remember { mutableStateOf(false) }
    Row(
        Modifier
            .fillMaxWidth()
            .background(AtollColors.Chrome)
            .padding(horizontal = 6.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceAround,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = { model.goBack() }, enabled = page.canGoBack) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back))
        }
        IconButton(onClick = model::goForward, enabled = page.canGoForward) {
            Icon(Icons.AutoMirrored.Filled.ArrowForward, stringResource(R.string.forward))
        }
        IconButton(onClick = model::newTab) {
            Icon(Icons.Filled.Add, stringResource(R.string.new_tab))
        }
        IconButton(onClick = { model.show(Screen.Search) }) {
            Icon(Icons.Filled.Search, stringResource(R.string.quick_search))
        }
        IconButton(onClick = { model.show(Screen.Tabs) }) {
            Box(
                Modifier
                    .size(24.dp)
                    .border(2.dp, AtollColors.Text, RoundedCornerShape(6.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    if (tabCount > 99) "∞" else tabCount.toString(),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = AtollColors.Text,
                )
            }
        }
        Box {
            IconButton(onClick = { menu = true }) {
                Icon(Icons.Filled.MoreVert, stringResource(R.string.menu))
            }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                if (page.url.isNotEmpty()) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.share)) },
                        onClick = {
                            menu = false
                            val share = Intent(Intent.ACTION_SEND)
                                .setType("text/plain")
                                .putExtra(Intent.EXTRA_TEXT, page.url)
                            context.startActivity(Intent.createChooser(share, null))
                        },
                    )
                }
                if (model.views.privateTabsSupported) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.new_private_tab)) },
                        onClick = {
                            menu = false
                            model.newPrivateTab()
                        },
                    )
                }
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.archive)) },
                    onClick = {
                        menu = false
                        model.show(Screen.Archive)
                    },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.settings)) },
                    onClick = {
                        menu = false
                        model.show(Screen.Settings)
                    },
                )
            }
        }
    }
}

@Composable
private fun StartPage() {
    Column(
        Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Image(painterResource(R.drawable.logo), contentDescription = null, modifier = Modifier.size(96.dp))
        Spacer(Modifier.height(16.dp))
        Text("Atoll", fontSize = 30.sp, fontWeight = FontWeight.Bold, color = AtollColors.Text)
        Spacer(Modifier.height(8.dp))
        Text(
            stringResource(R.string.start_hint),
            color = AtollColors.TextFaint,
            fontSize = 13.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

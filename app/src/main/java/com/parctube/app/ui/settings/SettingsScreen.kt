package com.parctube.app.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.delay
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ListItem
import androidx.tv.material3.ListItemDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Switch
import androidx.tv.material3.Text
import com.parctube.app.BuildConfig
import com.parctube.app.data.SignInState
import com.parctube.app.data.Settings
import com.parctube.app.data.YouTubeRepository
import com.parctube.app.ui.components.RequestInitialFocus
import com.parctube.app.ui.theme.Parc
import com.parctube.app.update.Updater
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen(onAccount: () -> Unit, onDeviceInfo: () -> Unit, onKeyMap: () -> Unit = {}, onLinkTv: () -> Unit = {}) {
    val v by Settings.values.collectAsState()
    val update by Updater.state.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var account by remember { mutableStateOf<SignInState>(SignInState.Unknown) }
    val first = remember { FocusRequester() }
    val accountVersion by YouTubeRepository.accountVersion.collectAsState()
    var accounts by remember { mutableStateOf(emptyList<YouTubeRepository.AccountInfo>()) }
    LaunchedEffect(accountVersion) {
        account = runCatching { YouTubeRepository.signInState() }.getOrDefault(SignInState.SignedOut)
        accounts = runCatching { YouTubeRepository.accounts() }.getOrDefault(emptyList())
    }
    val remoteName by com.parctube.app.remote.RemoteControl.connected.collectAsState()

    LazyColumn(
        Modifier.fillMaxSize().background(Parc.Background),
        contentPadding = PaddingValues(horizontal = 32.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        item { Text("Settings", style = MaterialTheme.typography.headlineSmall) }

        item { Header("Updates") }
        item {
            val (label, action) = when (val s = update) {
                is Updater.State.Available -> "Install ${s.release.name}" to { scope.launch { Updater.downloadAndInstall(context, s.release) }; Unit }
                is Updater.State.NeedsPermission -> "Allow ParcTube to install updates" to {
                    Updater.openInstallPermissionSettings(context); Unit
                }
                else -> "Check for updates" to { scope.launch { Updater.check() }; Unit }
            }
            val status = when (val s = update) {
                Updater.State.Idle -> "Installed: ${BuildConfig.VERSION_NAME}"
                Updater.State.Checking -> "Checking GitHub…"
                Updater.State.UpToDate -> "Up to date (${BuildConfig.VERSION_NAME})"
                is Updater.State.Available -> "New: ${s.release.name} (you have ${BuildConfig.VERSION_NAME})"
                is Updater.State.Downloading -> "Downloading ${s.release.name}: ${s.percent}%"
                is Updater.State.Installing -> "Confirm the install on screen"
                is Updater.State.NeedsPermission ->
                    "One-time step: Settings → My Fire TV → Developer options → Install unknown apps → ParcTube: ON. Then try again."
                is Updater.State.Failed -> "Update check failed: ${s.message}"
            }
            Row(label, status, Modifier.focusRequester(first), onClick = action)
        }
        item {
            Toggle("Check for updates on launch", v.checkUpdates) { on -> Settings.update { it.copy(checkUpdates = on) } }
        }

        item { Header("Account") }
        item {
            val status = when (val a = account) {
                is SignInState.SignedIn -> "Signed in as ${a.name ?: "YouTube account"}"
                SignInState.Unknown -> "…"
                else -> "Not signed in"
            }
            Row("YouTube account", status + if (accounts.size > 1) " · ${accounts.size} accounts saved" else "", opensScreen = true, onClick = onAccount)
        }
        // Switch between saved accounts, like SmartTube.
        accounts.forEach { a ->
            item {
                Row(
                    (if (a.selected) "✓ " else "") + a.name.ifBlank { a.email ?: "Account" },
                    if (a.selected) "In use · OK to sign out of it (it stays saved)" else "OK to switch to this account" + (a.email?.let { " · $it" } ?: ""),
                    onClick = { scope.launch { if (a.selected) YouTubeRepository.useNoAccount() else YouTubeRepository.selectAccount(a) } },
                )
            }
        }
        if (accounts.isNotEmpty()) {
            item { Row("Add another account", "Sign in with a code on your phone", opensScreen = true, onClick = onAccount) }
            item {
                var confirm by remember { mutableStateOf(false) }
                val current = accounts.firstOrNull { it.selected }
                if (current != null) {
                    Row(
                        if (confirm) "Press OK again to remove ${current.name}" else "Remove the account in use",
                        "Deletes it from this TV",
                        onClick = { if (confirm) scope.launch { YouTubeRepository.removeAccount(current) } else confirm = true },
                    )
                }
            }
        }

        item { Header("Phone and remote") }
        item {
            Row(
                "Link with TV code",
                remoteName?.let { "Connected: $it" } ?: "Send videos from the YouTube app on your phone",
                opensScreen = true,
                onClick = onLinkTv,
            )
        }
        item {
            Toggle("Allow phones to control ParcTube", v.remoteControl) { on ->
                Settings.update { it.copy(remoteControl = on) }
                if (on) com.parctube.app.remote.RemoteControl.start() else com.parctube.app.remote.RemoteControl.stop()
            }
        }
        item { Row("Remote buttons", "Choose what Menu, hold OK and colour keys do in the player", opensScreen = true, onClick = onKeyMap) }

        item { Header("Playback") }
        item {
            val options = listOf(2160, 1440, 1080, 720, 480)
            Row("Video quality", "${v.maxQuality}p, or the best below it · press OK to change", onClick = {
                val next = options[(options.indexOf(v.maxQuality) + 1).mod(options.size)]
                Settings.update { it.copy(maxQuality = next) }
            })
        }
        item {
            val options = listOf("auto", "vp9", "avc", "av1")
            val label = mapOf("auto" to "Auto (best your TV decodes in hardware)", "vp9" to "VP9", "avc" to "AVC (H.264)", "av1" to "AV1")
            Row("Video codec", "${label[v.videoCodec] ?: v.videoCodec} · press OK to change", onClick = {
                val next = options[(options.indexOf(v.videoCodec) + 1).mod(options.size)]
                Settings.update { it.copy(videoCodec = next) }
            })
        }
        item {
            Toggle("Adaptive quality", v.adaptiveQuality, "Off: one sharp format from the first frame. On: drops quality on slow networks") { on ->
                Settings.update { it.copy(adaptiveQuality = on) }
            }
        }
        item {
            Toggle("SABR streaming", v.sabrStreaming, "Plays YouTube's newer stream format directly, so videos get full quality") { on ->
                Settings.update { it.copy(sabrStreaming = on) }
            }
        }
        item {
            Toggle("Preload videos while browsing", v.preloadOnFocus, "Fetches a video's streams when its card stays focused, so it starts sooner") { on ->
                Settings.update { it.copy(preloadOnFocus = on) }
            }
        }
        item { Toggle("Autoplay next video", v.autoplay) { on -> Settings.update { it.copy(autoplay = on) } } }
        item {
            Toggle("Auto frame rate", v.autoFrameRate, "Switches the TV to 24/25/50/60 Hz to match the video, so motion doesn't judder") { on ->
                Settings.update { it.copy(autoFrameRate = on) }
            }
        }
        item {
            Toggle("Show dislikes", v.showDislikes, "Like and dislike counts from Return YouTube Dislike in the player") { on ->
                Settings.update { it.copy(showDislikes = on) }
            }
        }
        item { Toggle("Normalize loudness", v.normalizeLoudness) { on -> Settings.update { it.copy(normalizeLoudness = on) } } }
        item {
            Toggle("Remember speed per channel", v.rememberChannelSpeed, "${v.channelSpeeds.size} channels saved") { on ->
                Settings.update { it.copy(rememberChannelSpeed = on) }
            }
        }
        item {
            val langs = listOf("" to "Off", "en" to "English", "fr" to "French", "es" to "Spanish", "de" to "German", "pt" to "Portuguese")
            val i = langs.indexOfFirst { it.first == v.captionLanguage }.coerceAtLeast(0)
            Row("Captions by default", langs[i].second + " · press OK to change", onClick = {
                Settings.update { it.copy(captionLanguage = langs[(i + 1) % langs.size].first) }
            })
        }

        item { Header("Feed") }
        item { Toggle("Hide Shorts", v.hideShorts) { on -> Settings.update { it.copy(hideShorts = on) } } }
        if (v.channelGroups.isEmpty()) {
            item { Row("Channel groups", "Hold OK on a video or channel, then \"Add channel to a group\". Groups show as Home rows.") {} }
        }
        v.channelGroups.forEach { g ->
            item {
                var confirm by remember { mutableStateOf(false) }
                Row(
                    "Group: ${g.name}",
                    if (confirm) "Press OK again to delete this group" else g.channels.joinToString { it.name }.ifBlank { "No channels" },
                    onClick = {
                        if (confirm) Settings.update { s -> s.copy(channelGroups = s.channelGroups.filter { it.name != g.name }) } else confirm = true
                    },
                )
            }
        }

        item { Header("SponsorBlock: skip automatically") }
        Settings.CATEGORIES.forEach { (id, label) ->
            item {
                Toggle(label, id in v.skipCategories) { on ->
                    Settings.update { it.copy(skipCategories = if (on) it.skipCategories + id else it.skipCategories - id) }
                }
            }
        }

        item { Header("About") }
        item { Row("Device info", "Chipset, memory, decoders", opensScreen = true, onClick = onDeviceInfo) }
        item { Row("ParcTube ${BuildConfig.VERSION_NAME}", "Built on SmartTube's YouTube library · GPL-3.0") {} }
    }
    RequestInitialFocus(first, true)
}

@Composable
private fun Header(text: String) {
    Text(text.uppercase(), style = MaterialTheme.typography.labelSmall, color = Parc.Accent, modifier = Modifier.padding(top = 22.dp, bottom = 4.dp))
}

/** Title of the row that opened another screen: Back from that screen puts focus on it again. */
private var returnFocusTitle: String? = null

@Composable
private fun Row(title: String, subtitle: String, modifier: Modifier = Modifier, opensScreen: Boolean = false, onClick: () -> Unit) {
    val focus = remember { FocusRequester() }
    if (returnFocusTitle == title) {
        LaunchedEffect(Unit) {
            delay(80)
            if (runCatching { focus.requestFocus() }.isSuccess) returnFocusTitle = null
        }
    }
    ListItem(
        selected = false,
        onClick = { if (opensScreen) returnFocusTitle = title; onClick() },
        modifier = modifier.focusRequester(focus),
        colors = ListItemDefaults.colors(focusedContainerColor = Parc.SurfaceHigh, focusedContentColor = Parc.Text),
        headlineContent = { Text(title) },
        supportingContent = { Text(subtitle, color = Parc.TextSoft) },
    )
}

@Composable
private fun Toggle(title: String, checked: Boolean, subtitle: String? = null, onChange: (Boolean) -> Unit) {
    ListItem(
        selected = false,
        onClick = { onChange(!checked) },
        colors = ListItemDefaults.colors(focusedContainerColor = Parc.SurfaceHigh, focusedContentColor = Parc.Text),
        headlineContent = { Text(title) },
        supportingContent = subtitle?.let { { Text(it, color = Parc.TextSoft) } },
        trailingContent = { Switch(checked = checked, onCheckedChange = null) },
    )
}

package com.parctube.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.DrawerValue
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.ModalNavigationDrawer
import androidx.tv.material3.NavigationDrawerItem
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import com.parctube.app.data.Channel
import com.parctube.app.data.ItemKind
import com.parctube.app.data.Settings
import com.parctube.app.data.Video
import com.parctube.app.data.YouTubeRepository
import com.parctube.app.player.PlayerScreen
import com.parctube.app.ui.CrashReportScreen
import com.parctube.app.ui.browse.ChannelScreen
import com.parctube.app.ui.browse.LibraryScreen
import com.parctube.app.ui.browse.PlaylistScreen
import com.parctube.app.ui.browse.SearchScreen
import com.parctube.app.ui.browse.SubscriptionsScreen
import com.parctube.app.ui.deviceinfo.DeviceInfoScreen
import com.parctube.app.ui.home.HomeScreen
import com.parctube.app.ui.settings.SettingsScreen
import com.parctube.app.ui.signin.SignInScreen
import com.parctube.app.ui.theme.Parc
import com.parctube.app.ui.theme.ParcTheme
import com.parctube.app.update.Updater

enum class Tab(val label: String, val icon: ImageVector) {
    Home("Home", Icons.Filled.Home),
    Search("Search", Icons.Filled.Search),
    Subscriptions("Subscriptions", Icons.Filled.List),
    Notifications("Notifications", Icons.Filled.Notifications),
    Library("Library", Icons.Filled.Star),
    Settings("Settings", Icons.Filled.Settings),
}

sealed interface Route {
    data class Main(val tab: Tab) : Route
    data class ChannelPage(val id: String, val name: String) : Route
    data class Playlist(val item: Video) : Route
    data class Player(val video: Video, val startAtMs: Long? = null) : Route
    data object SignIn : Route
    data object DeviceInfo : Route
    data object KeyMap : Route
    data object LinkTv : Route
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // `adb shell am start -n com.parctube.app/.MainActivity -e video <id>` opens a video
        // directly (used by the emulator tests).
        val startVideo = intent?.getStringExtra("video")
        intent?.getLongExtra("osdTimeoutMs", 0L)?.takeIf { it > 0 }?.let { com.parctube.app.player.PlayerTuning.osdTimeoutMs = it }
        setContent { ParcTheme { App(startVideo = startVideo, onExit = ::finish) } }
    }
}

@Composable
private fun App(startVideo: String? = null, onExit: () -> Unit) {
    val context = LocalContext.current
    var crash by remember { mutableStateOf(CrashReporter.lastCrash(context)) }
    crash?.let { report ->
        CrashReportScreen(report, onDismiss = { CrashReporter.clear(context); crash = null })
        return
    }

    LaunchedEffect(Unit) { if (Settings.current.checkUpdates) Updater.check() }

    val stack = remember {
        mutableStateListOf<Route>(Route.Main(Tab.Home)).apply {
            if (startVideo != null) add(Route.Player(Video(id = startVideo, title = "", channel = "")))
        }
    }
    val saveable = rememberSaveableStateHolder()
    fun push(route: Route) { stack.add(route) }
    fun pop() { if (stack.size > 1) stack.removeAt(stack.lastIndex) else onExit() }

    // Videos play; channels and playlists open their page.
    val open: (Video) -> Unit = { item ->
        when (item.kind) {
            ItemKind.Video -> push(Route.Player(item))
            ItemKind.Channel -> push(Route.ChannelPage(item.id, item.title))
            ItemKind.Playlist -> push(Route.Playlist(item))
        }
    }

    val top = stack.last()
    // The player handles Back itself (hide controls first).
    if (top !is Route.Player) {
        BackHandler {
            if (top is Route.Main && top.tab != Tab.Home) stack[stack.lastIndex] = Route.Main(Tab.Home) else pop()
        }
    }

    saveable.SaveableStateProvider(top.toString()) {
        when (top) {
            is Route.Main -> MainShell(
                tab = top.tab,
                onTab = { stack[stack.lastIndex] = Route.Main(it) },
                onOpen = open,
                onChannel = { push(Route.ChannelPage(it.id, it.name)) },
                onSignIn = { push(Route.SignIn) },
                onDeviceInfo = { push(Route.DeviceInfo) },
                onKeyMap = { push(Route.KeyMap) },
                onLinkTv = { push(Route.LinkTv) },
            )
            is Route.Player -> PlayerScreen(
                video = top.video,
                startAtMs = top.startAtMs,
                onExit = ::pop,
                onOpenChannel = { id, name -> stack[stack.lastIndex] = Route.ChannelPage(id, name) },
            )
            is Route.ChannelPage -> ChannelScreen(top.id, top.name, onOpen = open)
            is Route.Playlist -> PlaylistScreen(top.item, onOpen = open)
            Route.SignIn -> SignInScreen(onSignedIn = ::pop)
            Route.DeviceInfo -> DeviceInfoScreen()
            Route.KeyMap -> com.parctube.app.ui.settings.KeyMapScreen()
            Route.LinkTv -> com.parctube.app.ui.settings.LinkTvScreen()
        }
    }
    com.parctube.app.ui.components.CardMenuHost(onOpenChannel = { id, name -> push(Route.ChannelPage(id, name)) })
    // Videos sent from a phone ("Link with TV code") open the player.
    LaunchedEffect(Unit) {
        com.parctube.app.remote.RemoteControl.openRequests.collect { req ->
            val current = stack.last()
            if (current is Route.Player && current.video.id == req.videoId) return@collect
            if (current is Route.Player) stack[stack.lastIndex] = Route.Player(Video(id = req.videoId, title = "", channel = ""), req.positionMs)
            else push(Route.Player(Video(id = req.videoId, title = "", channel = ""), req.positionMs))
        }
    }
}

/**
 * Home A layout: a collapsed icon rail that expands into a labelled sidebar (with pinned
 * channels) only while it has focus, dimming the content behind it.
 */
@Composable
private fun MainShell(
    tab: Tab,
    onTab: (Tab) -> Unit,
    onOpen: (Video) -> Unit,
    onChannel: (Channel) -> Unit,
    onSignIn: () -> Unit,
    onDeviceInfo: () -> Unit,
    onKeyMap: () -> Unit,
    onLinkTv: () -> Unit,
) {
    val account by YouTubeRepository.accountVersion.collectAsState()
    var pinned by remember { mutableStateOf(emptyList<Channel>()) }
    LaunchedEffect(account) { pinned = runCatching { YouTubeRepository.subscribedChannels() }.getOrDefault(emptyList()).take(8) }

    // Entering the sidebar lands on the current tab, not whichever item is nearest on screen.
    val tabFocus = remember { Tab.entries.associateWith { FocusRequester() } }
    ModalNavigationDrawer(
        scrimBrush = SolidColor(Color(0xCC050608)),
        drawerContent = { drawerValue ->
            Column(
                Modifier
                    .fillMaxHeight()
                    .background(Parc.Background)
                    .padding(horizontal = 8.dp, vertical = 20.dp)
                    .verticalScroll(rememberScrollState())
                    .focusProperties { enter = { tabFocus.getValue(tab) } }
                    .focusGroup()
                    .selectableGroup(),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                val open = drawerValue == DrawerValue.Open
                Image(
                    painterResource(if (open) R.drawable.logo else R.drawable.logo_mark),
                    contentDescription = "ParcTube",
                    modifier = Modifier.padding(start = 10.dp, bottom = 12.dp).height(28.dp),
                )
                Tab.entries.forEach { t ->
                    NavigationDrawerItem(
                        selected = tab == t,
                        onClick = { onTab(t) },
                        modifier = Modifier.focusRequester(tabFocus.getValue(t)),
                        leadingContent = { Icon(t.icon, contentDescription = null, modifier = Modifier.size(20.dp)) },
                    ) { Text(t.label) }
                }
                if (pinned.isNotEmpty()) {
                    if (open) {
                        Text(
                            "CHANNELS",
                            style = MaterialTheme.typography.labelSmall,
                            color = Parc.TextMuted,
                            modifier = Modifier.padding(start = 16.dp, top = 14.dp, bottom = 2.dp),
                        )
                    }
                    pinned.forEach { ch ->
                        NavigationDrawerItem(
                            selected = false,
                            onClick = { onChannel(ch) },
                            leadingContent = {
                                AsyncImage(
                                    model = ch.avatarUrl,
                                    contentDescription = null,
                                    modifier = Modifier.size(22.dp).clip(CircleShape).background(Parc.Surface),
                                )
                            },
                            trailingContent = if (ch.hasNew) ({ Box(Modifier.size(7.dp).clip(CircleShape).background(Parc.Accent)) }) else null,
                        ) { Text(ch.name, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    }
                }
            }
        },
    ) {
        Box(Modifier.fillMaxSize().padding(start = 64.dp)) {
            when (tab) {
                Tab.Home -> HomeScreen(onOpen = onOpen, onSignIn = onSignIn)
                Tab.Search -> SearchScreen(onOpen = onOpen)
                Tab.Subscriptions -> SubscriptionsScreen(onOpen = onOpen)
                Tab.Notifications -> com.parctube.app.ui.browse.NotificationsScreen(onOpen = onOpen)
                Tab.Library -> LibraryScreen(onOpen = onOpen)
                Tab.Settings -> SettingsScreen(onAccount = onSignIn, onDeviceInfo = onDeviceInfo, onKeyMap = onKeyMap, onLinkTv = onLinkTv)
            }
        }
    }
}

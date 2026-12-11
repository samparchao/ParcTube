package com.parctube.app.player

import android.view.KeyEvent as AndroidKeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.tv.material3.Button
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.ListItem
import androidx.tv.material3.ListItemDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import com.parctube.app.data.PlaybackQueue
import com.parctube.app.data.Settings
import com.parctube.app.data.Video
import com.parctube.app.ui.components.formatDuration
import com.parctube.app.ui.theme.Parc
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Side panels. [parent] is where Back goes: sub-menus of "More" return to it. */
private enum class Panel(val title: String, val parent: Panel? = null) {
    More("Player options"),
    Speed("Speed"), Format("Video format"), Captions("Captions"), Chapters("Chapters"),
    Sleep("Sleep timer"), Queue("Queue & up next"),
    Comments("Comments"), Playlist("Save to playlist"),
    Audio("Audio track", More), MoreSpeed("Speed", More), MoreFormat("Video format", More),
    MoreCaptions("Captions", More), MoreSleep("Sleep timer", More), MoreQueue("Queue & up next", More),
    Repeat("Repeat & shuffle", More), Zoom("Video zoom", More), Boost("Volume boost", More),
    CaptionStyle("Caption style", More), Bell("Channel notifications", More), MorePlaylist("Save to playlist", More),
    MoreComments("Comments", More),
}

/** The bottom control row, left to right. */
private enum class Control { Play, Previous, Next, Like, Subscribe, Channel, Format, Speed, Captions, Chapters, Skip, Sleep, Queue, Comments, Save, More }

/** Tunables; the emulator tests lengthen the auto-hide because screenshots there take seconds. */
object PlayerTuning {
    var osdTimeoutMs = 5_000L
}

private val PlayerAccent = Color(0xFFB98CFF)

/** Remote keys that can be remapped (Settings.KEYS), by Android key code. */
private val KEY_NAMES = mapOf(
    AndroidKeyEvent.KEYCODE_MENU to "menu", AndroidKeyEvent.KEYCODE_PROG_RED to "red", AndroidKeyEvent.KEYCODE_PROG_GREEN to "green",
    AndroidKeyEvent.KEYCODE_PROG_YELLOW to "yellow", AndroidKeyEvent.KEYCODE_PROG_BLUE to "blue",
    AndroidKeyEvent.KEYCODE_CHANNEL_UP to "channel_up", AndroidKeyEvent.KEYCODE_CHANNEL_DOWN to "channel_down",
    AndroidKeyEvent.KEYCODE_INFO to "info", AndroidKeyEvent.KEYCODE_GUIDE to "info",
)

private val ZOOM_LABELS = mapOf("fit" to "Fit", "zoom" to "Zoom to fill", "stretch" to "Stretch")
private val REPEAT_MODES = listOf(
    "off" to "Off (autoplay setting)", "one" to "Repeat this video", "all" to "Repeat list", "pause" to "Stop after each video",
)
private val BOOSTS = listOf(100, 150, 200, 250, 300)
private val CAPTION_SIZES = listOf(0.75f to "Small", 1f to "Normal", 1.3f to "Large", 1.6f to "Extra large")
private val CAPTION_COLORS = listOf("white" to "White", "yellow" to "Yellow")
private val CAPTION_BACKGROUNDS = listOf("none" to "None", "shadow" to "Outline", "dim" to "Dim box", "black" to "Black box")

private fun captionStyle(color: String, background: String): androidx.media3.ui.CaptionStyleCompat {
    val fg = if (color == "yellow") android.graphics.Color.YELLOW else android.graphics.Color.WHITE
    val bg = when (background) {
        "dim" -> 0x99000000.toInt()
        "black" -> android.graphics.Color.BLACK
        else -> android.graphics.Color.TRANSPARENT
    }
    val edge = if (background == "none" || background == "shadow") androidx.media3.ui.CaptionStyleCompat.EDGE_TYPE_OUTLINE
    else androidx.media3.ui.CaptionStyleCompat.EDGE_TYPE_NONE
    return androidx.media3.ui.CaptionStyleCompat(fg, bg, android.graphics.Color.TRANSPARENT, edge, android.graphics.Color.BLACK, null)
}
private val SPEEDS = listOf(0.5f, 0.75f, 1f, 1.1f, 1.25f, 1.5f, 1.75f, 2f, 2.5f, 3f)

/**
 * The player, modelled on SmartTube's: title on top, seek bar and one row of round icon buttons
 * at the bottom (the focused one is labelled), and an "Up next" row below it (press Down).
 * Menus open as a side panel.
 *
 * Remote: OK shows the controls. Left/Right seek 10 s when the controls are hidden (hold to go
 * faster). Play/Pause and Rewind/Fast-forward work any time. Menu opens Player options.
 * Back steps out one level at a time: sub-menu, menu, Up next row, controls, then the video.
 */
@Composable
fun PlayerScreen(video: Video, onExit: () -> Unit, onOpenChannel: (String, String) -> Unit, startAtMs: Long? = null) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val controller = remember { PlayerController(context, scope) }
    DisposableEffect(Unit) { onDispose { controller.release() } }
    LaunchedEffect(video.id, startAtMs) { controller.play(video, startAtMs = startAtMs) }

    // Phones linked with "Link with TV code" control this player.
    DisposableEffect(Unit) {
        com.parctube.app.remote.RemoteControl.target = object : com.parctube.app.remote.RemoteControl.Target {
            override fun play() = controller.player.play()
            override fun pause() = controller.player.pause()
            override fun seekTo(ms: Long) = controller.seekTo(ms)
            override fun next() = controller.playNext()
            override fun previous() = controller.restartOrPrevious()
            override fun stop() = onExit()
            override fun state() = Triple(controller.player.currentPosition, controller.player.duration.coerceAtLeast(0), controller.player.isPlaying)
        }
        onDispose { com.parctube.app.remote.RemoteControl.target = null }
    }

    val ui by controller.ui.collectAsState()
    LaunchedEffect(ui.video?.id, ui.durationMs > 0) {
        val v = ui.video ?: return@LaunchedEffect
        if (ui.durationMs > 0) com.parctube.app.remote.RemoteControl.postStarted(v.id, ui.positionMs, ui.durationMs, ui.isPlaying)
    }
    LaunchedEffect(ui.isPlaying) { com.parctube.app.remote.RemoteControl.postState() }
    var osd by remember { mutableStateOf(true) }
    var panel by remember { mutableStateOf<Panel?>(null) }
    var relatedOpen by remember { mutableStateOf(false) }
    var seekMs by remember { mutableStateOf<Long?>(null) }
    var lastInput by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var autoHiddenAt by remember { mutableLongStateOf(0L) }
    var focusSeekBar by remember { mutableStateOf(false) }
    // The control that opened the current panel gets focus back when it closes.
    var returnTo by remember { mutableStateOf(Control.Play) }
    var backDown by remember { mutableStateOf(false) }
    var chatOpen by remember { mutableStateOf(false) }
    // Hold OK while the controls are hidden: a remappable action instead of showing them.
    var okDown by remember { mutableStateOf(false) }
    var okLongFired by remember { mutableStateOf(false) }
    val settings by Settings.values.collectAsState()

    // Auto frame rate: match the TV's refresh rate to the video, restore it on the way out.
    val activity = context as? android.app.Activity
    val afr = remember { activity?.let { AutoFrameRate(it) } }
    LaunchedEffect(ui.videoFps, settings.autoFrameRate) {
        if (settings.autoFrameRate && ui.videoFps > 0f && afr != null) {
            if (afr.apply(ui.videoFps) && controller.player.isPlaying) {
                // Give the TV a moment to re-sync before playing on, so the first seconds aren't lost.
                controller.player.pause(); delay(2_500); controller.player.play()
            }
        } else if (!settings.autoFrameRate) afr?.restore()
    }
    DisposableEffect(Unit) { onDispose { afr?.restore() } }

    val root = remember { FocusRequester() }
    val seekBar = remember { FocusRequester() }
    val retryButton = remember { FocusRequester() }
    val controls = remember { Control.entries.associateWith { FocusRequester() } }
    val relatedFirst = remember { FocusRequester() }

    if (ui.finished) LaunchedEffect(Unit) { onExit() }

    // Auto-hide the controls while playing and nothing is open.
    LaunchedEffect(lastInput, osd, panel, relatedOpen, ui.isPlaying, seekMs) {
        if (osd && panel == null && !relatedOpen && ui.isPlaying && seekMs == null) {
            delay(PlayerTuning.osdTimeoutMs)
            osd = false
            autoHiddenAt = System.currentTimeMillis()
        }
    }
    // Commit a scrub shortly after the last key press.
    LaunchedEffect(seekMs) {
        val target = seekMs ?: return@LaunchedEffect
        delay(900)
        controller.seekTo(target)
        seekMs = null
    }
    LaunchedEffect(osd, panel, relatedOpen, ui.error) {
        delay(50)
        runCatching {
            when {
                ui.error != null -> retryButton.requestFocus()
                panel != null -> Unit
                relatedOpen -> relatedFirst.requestFocus()
                osd && focusSeekBar -> seekBar.requestFocus()
                osd -> controls.getValue(returnTo).requestFocus()
                else -> root.requestFocus()
            }
        }
        focusSeekBar = false
    }

    fun seekStep(deltaMs: Long, repeat: Int) {
        val accel = 1 + repeat / 4
        val base = seekMs ?: ui.positionMs
        val max = ui.durationMs.takeIf { it > 0 } ?: Long.MAX_VALUE
        seekMs = (base + deltaMs * accel).coerceIn(0, max)
    }

    fun open(p: Panel, from: Control? = null) {
        if (from != null) returnTo = from
        panel = p
    }

    /** A remapped remote button's action (see Settings.KEY_ACTIONS). */
    fun runAction(action: String?) {
        if (action == null || action == "none") return
        osd = true
        when (action) {
            "options" -> if (panel == Panel.More) panel = null else open(Panel.More, Control.More)
            "format" -> open(Panel.Format, Control.Format)
            "speed" -> open(Panel.Speed, Control.Speed)
            "captions" -> open(Panel.Captions, Control.Captions)
            "comments" -> if (ui.commentsKey != null) open(Panel.Comments, Control.Comments) else controller.toast("No comments for this video")
            "chat" -> if (ui.liveChatKey != null) chatOpen = !chatOpen else controller.toast("No live chat for this video")
            "like" -> controller.toggleLike()
            "subscribe" -> controller.toggleSubscribe()
            "playlist" -> open(Panel.Playlist, Control.Save)
            "up_next" -> if (ui.upNext.isNotEmpty()) relatedOpen = true
            "zoom" -> {
                val modes = listOf("fit", "zoom", "stretch")
                val next = modes[(modes.indexOf(settings.videoZoom) + 1) % modes.size]
                Settings.update { it.copy(videoZoom = next) }
                controller.toast("Video zoom: " + ZOOM_LABELS.getValue(next))
                osd = false
            }
            "next" -> controller.playNext()
            "previous" -> controller.restartOrPrevious()
            "skip_30" -> seekStep(30_000, 0)
            "back_30" -> seekStep(-30_000, 0)
            "repeat" -> {
                val next = REPEAT_MODES[(REPEAT_MODES.indexOfFirst { it.first == settings.repeatMode } + 1) % REPEAT_MODES.size]
                controller.setRepeat(next.first)
                controller.toast("Repeat: ${next.second}")
            }
            else -> Unit
        }
    }

    fun back() {
        lastInput = System.currentTimeMillis()
        val action = when {
            panel != null -> { panel = panel?.parent; "close menu" }
            relatedOpen -> { relatedOpen = false; "close up next" }
            seekMs != null -> { seekMs = null; "cancel seek" }
            osd && ui.error == null -> { osd = false; returnTo = Control.Play; "hide controls" }
            // The controls hid themselves a moment ago: this Back was meant for them, not the video.
            System.currentTimeMillis() - autoHiddenAt < 3_000 -> { autoHiddenAt = 0; "ignored after auto-hide" }
            else -> { onExit(); "exit" }
        }
        android.util.Log.i("PTPLAY", "back: $action")
    }
    // Fallback for when nothing in the player has focus.
    BackHandler(onBack = ::back)

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            // The key handler must come before focusable(): modifiers after the focus target
            // don't see keys while the root itself holds focus (controls hidden).
            .onPreviewKeyEvent { e ->
                // Back acts on release, and only for a press that started here, so a long or
                // repeated press can't skip several levels at once.
                // OK while the controls are hidden: short press shows them, holding it runs the "Hold OK" action.
                if (!osd && panel == null && ui.error == null && (e.key == Key.DirectionCenter || e.key == Key.Enter)) {
                    if (e.type == KeyEventType.KeyDown) {
                        if (e.nativeKeyEvent.repeatCount == 0) { okDown = true; okLongFired = false }
                        else if (e.nativeKeyEvent.repeatCount >= 1 && okDown && !okLongFired) {
                            okLongFired = true
                            runAction(settings.keyMap["ok_long"])
                        }
                    } else if (e.type == KeyEventType.KeyUp && okDown) {
                        okDown = false
                        if (!okLongFired) { lastInput = System.currentTimeMillis(); osd = true }
                    }
                    return@onPreviewKeyEvent true
                }
                if (e.key == Key.Back || e.key == Key.Escape) {
                    if (e.type == KeyEventType.KeyDown && e.nativeKeyEvent.repeatCount == 0) backDown = true
                    if (e.type == KeyEventType.KeyUp && backDown) { backDown = false; back() }
                    return@onPreviewKeyEvent true
                }
                if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                lastInput = System.currentTimeMillis()
                val repeat = e.nativeKeyEvent.repeatCount
                when (e.nativeKeyEvent.keyCode) {
                    AndroidKeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, AndroidKeyEvent.KEYCODE_MEDIA_PLAY, AndroidKeyEvent.KEYCODE_MEDIA_PAUSE -> {
                        controller.togglePlay(); osd = true; return@onPreviewKeyEvent true
                    }
                    AndroidKeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { osd = true; seekStep(30_000, repeat); return@onPreviewKeyEvent true }
                    AndroidKeyEvent.KEYCODE_MEDIA_REWIND -> { osd = true; seekStep(-30_000, repeat); return@onPreviewKeyEvent true }
                    AndroidKeyEvent.KEYCODE_MEDIA_NEXT -> { controller.playNext(); return@onPreviewKeyEvent true }
                    AndroidKeyEvent.KEYCODE_MEDIA_PREVIOUS -> { controller.restartOrPrevious(); return@onPreviewKeyEvent true }
                }
                KEY_NAMES[e.nativeKeyEvent.keyCode]?.let { name ->
                    if (repeat == 0) runAction(settings.keyMap[name])
                    return@onPreviewKeyEvent true
                }
                if (!osd && panel == null && ui.error == null) {
                    when (e.key) {
                        Key.DirectionLeft -> { osd = true; focusSeekBar = true; seekStep(-10_000, repeat); true }
                        Key.DirectionRight -> { osd = true; focusSeekBar = true; seekStep(10_000, repeat); true }
                        Key.NumPadEnter, Key.DirectionUp -> { osd = true; true }
                        Key.DirectionDown -> { osd = true; if (ui.upNext.isNotEmpty()) relatedOpen = true; true }
                        else -> false
                    }
                } else {
                    false
                }
            }
            .focusRequester(root)
            .focusable(),
    ) {
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    useController = false
                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                    keepScreenOn = true
                    setShutterBackgroundColor(android.graphics.Color.BLACK)
                    isFocusable = false
                    player = controller.player
                }
            },
            update = { view ->
                view.resizeMode = when (settings.videoZoom) {
                    "zoom" -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                    "stretch" -> AspectRatioFrameLayout.RESIZE_MODE_FILL
                    else -> AspectRatioFrameLayout.RESIZE_MODE_FIT
                }
                view.subtitleView?.let { sv ->
                    sv.setStyle(captionStyle(settings.captionColor, settings.captionBackground))
                    sv.setFractionalTextSize(androidx.media3.ui.SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * settings.captionScale)
                }
            },
            modifier = Modifier.fillMaxSize(),
        )

        if (chatOpen && ui.liveChatKey != null) {
            LiveChatOverlay(ui.liveChatKey!!, Modifier.align(Alignment.CenterEnd).padding(end = 24.dp, top = 80.dp, bottom = 120.dp))
        }

        if (ui.endedPaused && !osd) {
            Text(
                "Stopped after this video · OK for controls",
                color = Color.White,
                modifier = Modifier.align(Alignment.Center).background(Color(0xCC000000), RoundedCornerShape(20.dp))
                    .padding(horizontal = 18.dp, vertical = 8.dp),
            )
        }

        if (ui.loading && ui.error == null) {
            LoadingBadge(ui, Modifier.align(Alignment.Center))
        }

        ui.error?.let { message ->
            Column(
                Modifier.align(Alignment.Center).width(520.dp).background(Color(0xE6121418), RoundedCornerShape(16.dp)).padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Text("Can't play this video", style = MaterialTheme.typography.titleMedium)
                Text(message, color = Parc.TextSoft, style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(onClick = controller::retry, modifier = Modifier.focusRequester(retryButton)) { Text("Retry") }
                    if (ui.upNext.isNotEmpty() || PlaybackQueue.items.value.isNotEmpty()) Button(onClick = controller::playNext) { Text("Next video") }
                    Button(onClick = onExit) { Text("Back") }
                }
            }
        }

        ui.toast?.let { msg ->
            Text(
                msg,
                color = Color.White,
                modifier = Modifier.align(Alignment.TopCenter).padding(top = 24.dp)
                    .background(Color(0xCC000000), RoundedCornerShape(20.dp)).padding(horizontal = 18.dp, vertical = 8.dp),
            )
        }

        if (osd && ui.error == null) {
            Osd(
                ui = ui,
                seekMs = seekMs,
                panelOpen = panel != null,
                relatedOpen = relatedOpen,
                seekBar = seekBar,
                controls = controls,
                relatedFirst = relatedFirst,
                onSeekKey = { delta, repeat -> lastInput = System.currentTimeMillis(); seekStep(delta, repeat) },
                onSeekCommit = { seekMs?.let { controller.seekTo(it) }; seekMs = null },
                onControl = { c ->
                    lastInput = System.currentTimeMillis()
                    when (c) {
                        Control.Play -> controller.togglePlay()
                        Control.Previous -> controller.restartOrPrevious()
                        Control.Next -> controller.playNext()
                        Control.Like -> controller.toggleLike()
                        Control.Subscribe -> controller.toggleSubscribe()
                        Control.Channel -> ui.video?.channelId?.let { id -> onOpenChannel(id, ui.video?.channel.orEmpty()) }
                        Control.Format -> open(Panel.Format, c)
                        Control.Speed -> open(Panel.Speed, c)
                        Control.Captions -> open(Panel.Captions, c)
                        Control.Chapters -> open(Panel.Chapters, c)
                        Control.Skip -> controller.setSkipEnabled(!ui.skipEnabled)
                        Control.Sleep -> open(Panel.Sleep, c)
                        Control.Queue -> open(Panel.Queue, c)
                        Control.Comments -> if (ui.isLive && ui.liveChatKey != null) chatOpen = !chatOpen else open(Panel.Comments, c)
                        Control.Save -> open(Panel.Playlist, c)
                        Control.More -> open(Panel.More, c)
                    }
                },
                onRelated = { relatedOpen = it },
                onPlay = { v -> relatedOpen = false; returnTo = Control.Play; controller.play(v) },
            )
        }

        panel?.let { p ->
            SidePanel(p, ui, controller, onPanel = { panel = it }, onChat = { chatOpen = !chatOpen; panel = null }, modifier = Modifier.align(Alignment.CenterEnd))
        }
    }
}

/** "Loading…" plus what is happening, so a slow start doesn't look frozen. */
@Composable
private fun LoadingBadge(ui: PlayerUi, modifier: Modifier) {
    Column(
        modifier.background(Color(0x99000000), RoundedCornerShape(12.dp)).padding(horizontal = 20.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("Loading…", color = Color.White, fontSize = 16.sp)
        val detail = when {
            ui.streamType == null -> "Getting streams from YouTube"
            ui.positionMs > 0 -> "Buffering"
            else -> "Starting ${ui.formatLabel ?: ui.streamType}"
        }
        Text(detail, color = Parc.TextSoft, fontSize = 12.sp)
    }
}

@Composable
private fun Osd(
    ui: PlayerUi,
    seekMs: Long?,
    panelOpen: Boolean,
    relatedOpen: Boolean,
    seekBar: FocusRequester,
    controls: Map<Control, FocusRequester>,
    relatedFirst: FocusRequester,
    onSeekKey: (Long, Int) -> Unit,
    onSeekCommit: () -> Unit,
    onControl: (Control) -> Unit,
    onRelated: (Boolean) -> Unit,
    onPlay: (Video) -> Unit,
) {
    val video = ui.video ?: return
    val endPad = if (panelOpen) 372.dp else 32.dp
    Box(Modifier.fillMaxSize()) {
        // Top: title and details, clock.
        Box(Modifier.fillMaxWidth().height(130.dp).background(Brush.verticalGradient(listOf(Color(0xB3000000), Color.Transparent))))
        Box(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(if (relatedOpen) 380.dp else 260.dp)
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xEB000000)))),
        )
        Column(Modifier.align(Alignment.TopStart).padding(start = 32.dp, top = 20.dp, end = 200.dp)) {
            Text(
                video.title.ifBlank { "Loading…" }, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = Color.White,
                maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            val votes = if (ui.likeCount != null || ui.dislikeCount != null) "👍 ${ui.likeCount ?: "–"}  👎 ${ui.dislikeCount ?: "–"}" else null
            val meta = listOfNotNull(video.channel.ifBlank { null }, ui.viewCount, ui.publishedDate, votes).joinToString(" · ")
            if (meta.isNotBlank()) Text(meta, fontSize = 13.sp, color = Parc.TextSoft, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (!panelOpen) Column(Modifier.align(Alignment.TopEnd).padding(top = 20.dp, end = 32.dp), horizontalAlignment = Alignment.End) {
            val now = System.currentTimeMillis()
            val fmt = SimpleDateFormat("HH:mm", Locale.getDefault())
            Text(fmt.format(Date(now)), fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
            if (ui.durationMs > 0) {
                val left = ((ui.durationMs - ui.positionMs) / ui.speed).toLong()
                Text("Ends at ${fmt.format(Date(now + left))}", fontSize = 12.sp, color = Parc.TextSoft)
            }
            ui.sleepAtMs?.let { Text("Sleep at ${fmt.format(Date(it))}", fontSize = 12.sp, color = Parc.TextSoft) }
            if (ui.sleepAfterVideo) Text("Sleep after this video", fontSize = 12.sp, color = Parc.TextSoft)
        }

        Column(
            Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(start = 32.dp, end = endPad, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            // Seek preview from the storyboard, above the scrub position.
            val sb = ui.storyboard
            if (seekMs != null && sb != null && ui.durationMs > 0) {
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val thumbW = 160.dp
                    val x = maxWidth * (seekMs.toFloat() / ui.durationMs) - thumbW / 2
                    Column(
                        Modifier.offset(x = x.coerceIn(0.dp, maxWidth - thumbW)),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        StoryboardThumb(sb, seekMs, thumbW, Modifier.background(Color.Black, RoundedCornerShape(6.dp)))
                        val chapter = ui.chapters.lastOrNull { it.startMs <= seekMs }?.title
                        Text(formatDuration(seekMs) + (chapter?.let { " · $it" } ?: ""), fontSize = 12.sp, color = Color.White, maxLines = 1)
                    }
                }
            }
            ui.currentChapter?.title?.let { Text(it, fontSize = 13.sp, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            SeekBar(
                positionMs = ui.positionMs,
                bufferedMs = ui.bufferedMs,
                durationMs = ui.durationMs,
                seekMs = seekMs,
                chapters = ui.chapters,
                segments = ui.segments,
                accent = PlayerAccent,
                modifier = Modifier
                    .focusRequester(seekBar)
                    .focusProperties { down = controls.getValue(Control.Play) }
                    .onPreviewKeyEvent { e ->
                        if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        when (e.key) {
                            Key.DirectionLeft -> { onSeekKey(-10_000, e.nativeKeyEvent.repeatCount); true }
                            Key.DirectionRight -> { onSeekKey(10_000, e.nativeKeyEvent.repeatCount); true }
                            Key.DirectionCenter, Key.Enter -> { onSeekCommit(); true }
                            else -> false
                        }
                    },
            )
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                val time = if (seekMs != null) "${formatDuration(ui.positionMs)} → ${formatDuration(seekMs)}"
                else "${formatDuration(ui.positionMs)} / ${formatDuration(ui.durationMs)}"
                Text(time, fontSize = 12.sp, color = Color.White)
                Spacer(Modifier.weight(1f))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (ui.segments.any { it.category == "sponsor" }) Text("Sponsor", fontSize = 12.sp, color = SponsorColor)
                    if (ui.segments.any { it.category == "selfpromo" }) Text("Self-promo", fontSize = 12.sp, color = PromoColor)
                    (ui.formatLabel ?: ui.streamType)?.let { Text(it, fontSize = 12.sp, color = Parc.TextSoft) }
                    Text("-" + formatDuration(((ui.durationMs - ui.positionMs) / ui.speed).toLong().coerceAtLeast(0)), fontSize = 12.sp, color = Parc.TextSoft)
                }
            }
            ControlRow(ui, controls, onControl, relatedFirst, onRelated)
            if (relatedOpen) RelatedRow(ui.upNext, relatedFirst, controls.getValue(Control.Play), onPlay)
            else if (ui.upNext.isNotEmpty()) Text("▾  Up next", fontSize = 12.sp, color = Parc.TextMuted)
        }
    }
}

/**
 * Round icon buttons that don't grow when focused (so nothing is clipped at the screen edge),
 * with the focused button's name and state written under the row.
 */
@Composable
private fun ControlRow(
    ui: PlayerUi,
    controls: Map<Control, FocusRequester>,
    onControl: (Control) -> Unit,
    relatedFirst: FocusRequester,
    onRelated: (Boolean) -> Unit,
) {
    val video = ui.video ?: return
    var focused by remember { mutableStateOf<Control?>(null) }
    val visible = Control.entries.filter {
        when (it) {
            Control.Chapters -> ui.chapters.isNotEmpty()
            Control.Channel, Control.Subscribe -> video.channelId != null
            Control.Comments -> ui.commentsKey != null || ui.liveChatKey != null
            Control.Save -> !video.id.contains("test:")
            else -> true
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            Modifier.padding(vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            visible.forEachIndexed { i, c ->
                val (icon, active) = when (c) {
                    Control.Play -> (if (ui.isPlaying) PlayerIcons.Pause else PlayerIcons.Play) to false
                    Control.Previous -> PlayerIcons.Previous to false
                    Control.Next -> PlayerIcons.Next to false
                    Control.Like -> PlayerIcons.ThumbUp to (ui.likeStatus == 1)
                    Control.Subscribe -> (if (ui.subscribed == true) PlayerIcons.Subscribed else PlayerIcons.Subscribe) to (ui.subscribed == true)
                    Control.Channel -> PlayerIcons.Channel to false
                    Control.Format -> PlayerIcons.Quality to false
                    Control.Speed -> PlayerIcons.Speed to (ui.speed != 1f)
                    Control.Captions -> PlayerIcons.Captions to false
                    Control.Chapters -> PlayerIcons.Chapters to false
                    Control.Skip -> PlayerIcons.Skip to ui.skipEnabled
                    Control.Sleep -> PlayerIcons.Sleep to (ui.sleepAtMs != null || ui.sleepAfterVideo)
                    Control.Queue -> PlayerIcons.Queue to false
                    Control.Comments -> (if (ui.isLive && ui.liveChatKey != null) PlayerIcons.Chat else PlayerIcons.Comment) to false
                    Control.Save -> PlayerIcons.PlaylistAdd to false
                    Control.More -> PlayerIcons.More to false
                }
                RoundButton(
                    icon = icon,
                    active = active,
                    big = c == Control.Play,
                    modifier = Modifier
                        .focusRequester(controls.getValue(c))
                        .focusProperties {
                            // Wrap around the row ends; Down goes to Up next.
                            if (i == 0) left = controls.getValue(visible.last())
                            if (i == visible.lastIndex) right = controls.getValue(visible.first())
                            if (ui.upNext.isNotEmpty()) down = relatedFirst
                        }
                        .onPreviewKeyEvent { e ->
                            if (e.type == KeyEventType.KeyDown && e.key == Key.DirectionDown && ui.upNext.isNotEmpty()) {
                                onRelated(true); true
                            } else {
                                false
                            }
                        }
                        .onFocusChanged { if (it.isFocused) focused = c },
                    onClick = { onControl(c) },
                )
            }
        }
        Text(focused?.let { describe(it, ui) } ?: " ", fontSize = 13.sp, color = Color.White, maxLines = 1)
    }
}

private fun describe(c: Control, ui: PlayerUi): String = when (c) {
    Control.Play -> if (ui.isPlaying) "Pause" else "Play"
    Control.Previous -> "Restart / previous video"
    Control.Next -> "Next video" + (PlaybackQueue.items.value.firstOrNull() ?: ui.upNext.firstOrNull())?.let { ": ${it.title}" }.orEmpty()
    Control.Like -> if (ui.likeStatus == 1) "Liked" else "Like"
    Control.Subscribe -> if (ui.subscribed == true) "Subscribed to ${ui.video?.channel.orEmpty()}" else "Subscribe to ${ui.video?.channel.orEmpty()}"
    Control.Channel -> "Open channel: ${ui.video?.channel.orEmpty()}"
    Control.Format -> "Video format" + (ui.formatLabel?.let { ": $it" } ?: "")
    Control.Speed -> "Speed: ${fmtSpeed(ui.speed)}×"
    Control.Captions -> "Captions"
    Control.Chapters -> "Chapters" + (ui.currentChapter?.let { ": ${it.title}" } ?: "")
    Control.Skip -> if (ui.skipEnabled) "Skip sponsors: On" else "Skip sponsors: Off"
    Control.Sleep -> "Sleep timer"
    Control.Queue -> "Queue & up next (${PlaybackQueue.items.value.size} queued)"
    Control.Comments -> if (ui.isLive && ui.liveChatKey != null) "Live chat" else "Comments"
    Control.Save -> "Save to playlist"
    Control.More -> "More options (repeat, zoom, volume boost, audio…)"
}

@Composable
private fun RoundButton(icon: ImageVector, active: Boolean, big: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val size = if (big) 48.dp else 40.dp
    Surface(
        onClick = onClick,
        modifier = modifier.size(size),
        shape = ClickableSurfaceDefaults.shape(CircleShape),
        // No scale-up on focus: a bright fill shows focus instead, so edge buttons never clip.
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f, pressedScale = 0.95f),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (active) PlayerAccent.copy(alpha = 0.35f) else Color(0x33FFFFFF),
            contentColor = if (active) PlayerAccent else Color.White,
            focusedContainerColor = Color.White,
            focusedContentColor = Color.Black,
            pressedContainerColor = Color(0xFFDDDDDD),
            pressedContentColor = Color.Black,
        ),
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(if (big) 28.dp else 22.dp))
        }
    }
}

/** Suggested videos under the controls, like SmartTube's related row. */
@Composable
private fun RelatedRow(videos: List<Video>, first: FocusRequester, up: FocusRequester, onPlay: (Video) -> Unit) {
    val state = rememberLazyListState()
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Up next", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
        LazyRow(state = state, horizontalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(vertical = 4.dp)) {
            itemsIndexed(videos, key = { i, v -> "$i:${v.id}" }) { i, v ->
                Surface(
                    onClick = { onPlay(v) },
                    modifier = Modifier.width(168.dp)
                        .then(if (i == 0) Modifier.focusRequester(first) else Modifier)
                        .focusProperties { this.up = up },
                    shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(8.dp)),
                    scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
                    colors = ClickableSurfaceDefaults.colors(
                        containerColor = Color(0x33FFFFFF), focusedContainerColor = Color.White, focusedContentColor = Color.Black,
                    ),
                ) {
                    Column {
                        Box {
                            AsyncImage(
                                model = v.thumbnailUrl, contentDescription = null, contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp)),
                            )
                            if (v.durationMs > 0) {
                                Text(
                                    formatDuration(v.durationMs), fontSize = 10.sp, color = Color.White,
                                    modifier = Modifier.align(Alignment.BottomEnd).padding(4.dp)
                                        .background(Color(0xCC000000), RoundedCornerShape(3.dp)).padding(horizontal = 4.dp),
                                )
                            }
                        }
                        Text(
                            v.title, fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 13.sp,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp).height(28.dp),
                        )
                    }
                }
            }
        }
    }
}

private fun fmtSpeed(s: Float) = if (s % 1f == 0f) s.toInt().toString() else s.toString()

@Composable
private fun SidePanel(panel: Panel, ui: PlayerUi, controller: PlayerController, onPanel: (Panel?) -> Unit, onChat: () -> Unit, modifier: Modifier) {
    if (panel == Panel.Comments || panel == Panel.MoreComments) {
        CommentsPanel(ui.commentsKey, sub = panel.parent != null, modifier = modifier)
        return
    }
    val first = remember(panel) { FocusRequester() }
    // Row of "More" that opened the current sub-menu: Back lands on it again, not on the top row.
    var moreReturn by remember { mutableStateOf(0) }
    val listState = remember(panel) { LazyListState(if (panel == Panel.More) (moreReturn - 4).coerceAtLeast(0) else 0) }
    LaunchedEffect(panel) { delay(50); runCatching { first.requestFocus() } }
    val queue by PlaybackQueue.items.collectAsState()
    val settings by Settings.values.collectAsState()
    val sub = panel.parent != null
    // A choice closes its menu; from a sub-menu of "More" it goes back to "More".
    val done: () -> Unit = { onPanel(panel.parent) }

    Column(
        modifier.fillMaxHeight().width(340.dp).background(Color(0xF20A0B0E)).padding(horizontal = 16.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text((if (sub) "‹  " else "") + panel.title, style = MaterialTheme.typography.titleMedium)
        LazyColumn(state = listState, verticalArrangement = Arrangement.spacedBy(2.dp), contentPadding = PaddingValues(vertical = 4.dp)) {
            // Focus starts on the current choice (or the first row), as in SmartTube.
            var firstUsed = false
            fun mod(isCurrent: Boolean = false, last: Boolean = false): Modifier =
                if (!firstUsed && (isCurrent || last)) { firstUsed = true; Modifier.focusRequester(first) } else Modifier
            fun <T> choices(list: List<T>, isCurrent: (T) -> Boolean): List<Modifier> {
                val currentIndex = list.indexOfFirst(isCurrent).coerceAtLeast(0)
                return list.indices.map { i -> mod(isCurrent = i == currentIndex) }
            }
            when (panel) {
                Panel.More -> {
                    // Each row knows its index; a row that opens a sub-menu remembers it so Back returns there.
                    var n = -1
                    fun row(title: String, value: String?, onClick: (Int) -> Unit) {
                        n++
                        val i = n
                        val m = mod(isCurrent = i == moreReturn)
                        item { Option(title, value, m) { onClick(i) } }
                    }
                    fun sub(title: String, value: String?, target: Panel) = row(title, value) { i -> moreReturn = i; onPanel(target) }
                    sub("Video format", ui.formatLabel, Panel.MoreFormat)
                    sub("Audio track", null, Panel.Audio)
                    sub("Speed", "${fmtSpeed(ui.speed)}×", Panel.MoreSpeed)
                    sub("Captions", null, Panel.MoreCaptions)
                    row("Skip sponsors", if (ui.skipEnabled) "On" else "Off") { controller.setSkipEnabled(!ui.skipEnabled) }
                    row("Normalize loudness", if (settings.normalizeLoudness) "On" else "Off") {
                        Settings.update { it.copy(normalizeLoudness = !it.normalizeLoudness) }
                    }
                    row("Adaptive quality", if (settings.adaptiveQuality) "On" else "Off · fixed format") {
                        Settings.update { it.copy(adaptiveQuality = !it.adaptiveQuality) }
                    }
                    sub("Sleep timer", null, Panel.MoreSleep)
                    sub("Queue & up next", "${queue.size} queued", Panel.MoreQueue)
                    sub(
                        "Repeat & shuffle",
                        REPEAT_MODES.firstOrNull { it.first == settings.repeatMode }?.second.orEmpty() + if (settings.shuffle) " · shuffle" else "",
                        Panel.Repeat,
                    )
                    sub("Video zoom", ZOOM_LABELS[settings.videoZoom], Panel.Zoom)
                    sub("Volume boost", if (settings.volumeBoost <= 100) "Off" else "${settings.volumeBoost}%", Panel.Boost)
                    sub("Caption style", null, Panel.CaptionStyle)
                    if (ui.video?.id?.contains("test:") != true) sub("Save to playlist", null, Panel.MorePlaylist)
                    if (ui.commentsKey != null) sub("Comments", null, Panel.MoreComments)
                    if (ui.liveChatKey != null) row("Live chat", "show / hide") { onChat() }
                    if (ui.bell.isNotEmpty()) sub("Channel notifications", ui.bell.firstOrNull { it.selected }?.title, Panel.Bell)
                    row("Auto frame rate", if (settings.autoFrameRate) "On" else "Off") {
                        Settings.update { it.copy(autoFrameRate = !it.autoFrameRate) }
                    }
                    item {
                        Text(
                            listOfNotNull(ui.streamType, ui.formatLabel).joinToString(" · "),
                            fontSize = 11.sp, color = Parc.TextMuted, modifier = Modifier.padding(top = 8.dp, start = 12.dp),
                        )
                    }
                }
                Panel.Speed, Panel.MoreSpeed -> {
                    val mods = choices(SPEEDS) { it == ui.speed }
                    SPEEDS.forEachIndexed { i, s ->
                        item { Option("${fmtSpeed(s)}×", null, mods[i], selected = s == ui.speed, radio = true) { controller.setSpeed(s); done() } }
                    }
                    if (ui.video?.channelId != null && settings.rememberChannelSpeed) {
                        item { Text("Saved for ${ui.video.channel.ifBlank { "this channel" }}", fontSize = 12.sp, color = Parc.TextMuted) }
                    }
                }
                Panel.Format, Panel.MoreFormat -> {
                    val options = controller.formatOptions()
                    val mods = choices(options) { it.selected }
                    options.forEachIndexed { i, o ->
                        item { Option(o.label, null, mods[i], selected = o.selected, radio = true) { o.select(); done() } }
                    }
                    if (options.size <= 1) {
                        item {
                            Text(
                                if (ui.streamType?.startsWith("Low") == true) "YouTube only sent a single low-quality stream for this video."
                                else "Formats appear once the video has loaded.",
                                fontSize = 12.sp, color = Parc.TextMuted,
                            )
                        }
                    } else {
                        item {
                            Text(
                                "Your choice becomes the default for the next videos.",
                                fontSize = 11.sp, color = Parc.TextMuted, modifier = Modifier.padding(top = 6.dp, start = 12.dp),
                            )
                        }
                    }
                }
                Panel.Audio -> {
                    val options = controller.audioOptions()
                    val mods = choices(options) { it.selected }
                    options.forEachIndexed { i, o -> item { Option(o.label, null, mods[i], selected = o.selected, radio = true) { o.select(); done() } } }
                    if (options.isEmpty()) item { Text("No audio tracks to choose from.", fontSize = 12.sp, color = Parc.TextMuted, modifier = mod(last = true).focusable()) }
                }
                Panel.Captions, Panel.MoreCaptions -> {
                    val options = controller.captionOptions()
                    val mods = choices(options) { it.selected }
                    options.forEachIndexed { i, o -> item { Option(o.label, null, mods[i], selected = o.selected, radio = true) { o.select(); done() } } }
                }
                Panel.Chapters -> {
                    val mods = choices(ui.chapters) { it == ui.currentChapter }
                    ui.chapters.forEachIndexed { i, c ->
                        item {
                            Option(c.title, formatDuration(c.startMs), mods[i], selected = c == ui.currentChapter) { controller.seekTo(c.startMs); done() }
                        }
                    }
                }
                Panel.Sleep, Panel.MoreSleep -> {
                    val m = mod(last = true)
                    item { Option("Off", null, m, selected = ui.sleepAtMs == null && !ui.sleepAfterVideo, radio = true) { controller.setSleep(null); done() } }
                    item { Option("End of this video", null, selected = ui.sleepAfterVideo, radio = true) { controller.setSleep(null, afterVideo = true); done() } }
                    listOf(15, 30, 45, 60, 90).forEach { min ->
                        item { Option("$min minutes", null, radio = true) { controller.setSleep(min); done() } }
                    }
                }
                Panel.Repeat -> {
                    val mods = choices(REPEAT_MODES) { it.first == settings.repeatMode }
                    REPEAT_MODES.forEachIndexed { i, (mode, label) ->
                        item { Option(label, null, mods[i], selected = mode == settings.repeatMode, radio = true) { controller.setRepeat(mode) } }
                    }
                    item { Option("Shuffle queue and up next", if (settings.shuffle) "On" else "Off") { controller.setShuffle(!settings.shuffle) } }
                }
                Panel.Zoom -> {
                    val modes = ZOOM_LABELS.entries.toList()
                    val mods = choices(modes) { it.key == settings.videoZoom }
                    modes.forEachIndexed { i, (mode, label) ->
                        item { Option(label, null, mods[i], selected = mode == settings.videoZoom, radio = true) { Settings.update { it.copy(videoZoom = mode) }; done() } }
                    }
                }
                Panel.Boost -> {
                    val mods = choices(BOOSTS) { it == settings.volumeBoost }
                    BOOSTS.forEachIndexed { i, pct ->
                        item {
                            Option(if (pct == 100) "Off" else "$pct%", null, mods[i], selected = pct == settings.volumeBoost, radio = true) {
                                controller.setVolumeBoost(pct); done()
                            }
                        }
                    }
                    item { Text("Louder than 100% for quiet videos. High levels can distort.", fontSize = 11.sp, color = Parc.TextMuted, modifier = Modifier.padding(start = 12.dp, top = 6.dp)) }
                }
                Panel.CaptionStyle -> {
                    val m = mod(last = true)
                    item {
                        Option("Size", CAPTION_SIZES.firstOrNull { it.first == settings.captionScale }?.second ?: "Normal", m) {
                            val i = CAPTION_SIZES.indexOfFirst { it.first == settings.captionScale }
                            Settings.update { it.copy(captionScale = CAPTION_SIZES[(i + 1).mod(CAPTION_SIZES.size)].first) }
                        }
                    }
                    item {
                        Option("Text colour", CAPTION_COLORS.firstOrNull { it.first == settings.captionColor }?.second) {
                            val i = CAPTION_COLORS.indexOfFirst { it.first == settings.captionColor }
                            Settings.update { it.copy(captionColor = CAPTION_COLORS[(i + 1).mod(CAPTION_COLORS.size)].first) }
                        }
                    }
                    item {
                        Option("Background", CAPTION_BACKGROUNDS.firstOrNull { it.first == settings.captionBackground }?.second) {
                            val i = CAPTION_BACKGROUNDS.indexOfFirst { it.first == settings.captionBackground }
                            Settings.update { it.copy(captionBackground = CAPTION_BACKGROUNDS[(i + 1).mod(CAPTION_BACKGROUNDS.size)].first) }
                        }
                    }
                    item { Text("Press OK to change. Auto-translate is in Captions.", fontSize = 11.sp, color = Parc.TextMuted, modifier = Modifier.padding(start = 12.dp, top = 6.dp)) }
                }
                Panel.Bell -> {
                    val mods = choices(ui.bell) { it.selected }
                    ui.bell.forEachIndexed { i, b ->
                        item { Option(b.title, null, mods[i], selected = b.selected, radio = true) { controller.setBell(b); done() } }
                    }
                }
                Panel.Playlist, Panel.MorePlaylist -> {
                    item { PlaylistChooser(controller, mod(last = true)) }
                }
                Panel.Comments, Panel.MoreComments -> Unit
                Panel.Queue, Panel.MoreQueue -> {
                    if (queue.isEmpty()) item { Text("Long-press OK on any video to queue it.", fontSize = 12.sp, color = Parc.TextMuted) }
                    queue.forEach { v ->
                        val m = mod(last = true)
                        item { QueueRow(v, "Queued", m) { PlaybackQueue.remove(v); controller.play(v); onPanel(null) } }
                    }
                    if (queue.isNotEmpty()) item { Option("Clear queue", null) { PlaybackQueue.clear() } }
                    if (ui.upNext.isNotEmpty()) item { Text("UP NEXT", fontSize = 11.sp, color = PlayerAccent, modifier = Modifier.padding(top = 8.dp)) }
                    ui.upNext.forEach { v ->
                        val m = mod(last = true)
                        item { QueueRow(v, v.channel, m) { controller.play(v); onPanel(null) } }
                    }
                }
            }
        }
    }
}

@Composable
private fun Option(
    title: String,
    value: String?,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    radio: Boolean = false,
    onClick: () -> Unit,
) {
    ListItem(
        selected = selected,
        onClick = onClick,
        modifier = modifier,
        scale = ListItemDefaults.scale(focusedScale = 1f),
        colors = ListItemDefaults.colors(
            focusedContainerColor = Color.White, focusedContentColor = Color.Black,
            selectedContainerColor = Color(0x33B98CFF), selectedContentColor = Color.White,
            focusedSelectedContainerColor = Color.White, focusedSelectedContentColor = Color.Black,
        ),
        leadingContent = if (radio) ({ Radio(selected) }) else null,
        headlineContent = { Text(title, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        trailingContent = value?.let { { Text(it, fontSize = 12.sp) } },
    )
}

@Composable
private fun Radio(selected: Boolean) {
    Box(
        Modifier.size(16.dp).border(2.dp, if (selected) Parc.Accent else Color(0xFF9AA0A8), CircleShape).padding(4.dp),
    ) {
        if (selected) Box(Modifier.fillMaxSize().background(Parc.Accent, CircleShape))
    }
}

@Composable
private fun QueueRow(v: Video, sub: String, modifier: Modifier, onClick: () -> Unit) {
    ListItem(
        selected = false,
        onClick = onClick,
        modifier = modifier,
        scale = ListItemDefaults.scale(focusedScale = 1f),
        colors = ListItemDefaults.colors(focusedContainerColor = Color.White, focusedContentColor = Color.Black),
        leadingContent = {
            AsyncImage(
                model = v.thumbnailUrl,
                contentDescription = null,
                modifier = Modifier.width(80.dp).height(45.dp).background(Parc.Surface, RoundedCornerShape(6.dp)),
            )
        },
        headlineContent = { Text(v.title, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        supportingContent = { Text(sub, fontSize = 11.sp, maxLines = 1) },
    )
}

/** Comments, newest page first; OK on a comment with replies opens them, Back returns. */
@Composable
private fun CommentsPanel(key: String?, sub: Boolean, modifier: Modifier) {
    val scope = rememberCoroutineScope()
    // A stack of comment threads: the video's comments, then any replies opened.
    val stack = remember { mutableStateListOf<String>() }
    LaunchedEffect(key) { stack.clear(); key?.let { stack.add(it) } }
    val current = stack.lastOrNull()
    val comments = remember { mutableStateListOf<com.parctube.app.data.YouTubeRepository.Comment>() }
    var next by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val first = remember { FocusRequester() }
    LaunchedEffect(current) {
        comments.clear(); next = null; error = null
        val k = current ?: return@LaunchedEffect
        loading = true
        val page = runCatching { com.parctube.app.data.YouTubeRepository.comments(k) }.getOrNull()
        loading = false
        if (page == null) error = "Couldn't load comments." else { comments.addAll(page.comments); next = page.nextKey }
        delay(50); runCatching { first.requestFocus() }
    }

    Column(
        modifier.fillMaxHeight().width(460.dp).background(Color(0xF20A0B0E)).padding(horizontal = 16.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text((if (sub || stack.size > 1) "‹  " else "") + if (stack.size > 1) "Replies" else "Comments", style = MaterialTheme.typography.titleMedium)
        if (loading) Text("Loading…", fontSize = 13.sp, color = Parc.TextMuted)
        error?.let { Text(it, fontSize = 13.sp, color = Parc.TextMuted, modifier = Modifier.focusRequester(first).focusable()) }
        if (!loading && error == null && comments.isEmpty()) {
            Text("No comments.", fontSize = 13.sp, color = Parc.TextMuted, modifier = Modifier.focusRequester(first).focusable())
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (stack.size > 1) item { Option("‹  Back to comments", null) { stack.removeAt(stack.lastIndex) } }
            itemsIndexed(comments, key = { i, c -> "$i:${c.author}" }) { i, c ->
                Surface(
                    onClick = { c.repliesKey?.let { stack.add(it) } },
                    modifier = Modifier.fillMaxWidth().then(if (i == 0) Modifier.focusRequester(first) else Modifier),
                    shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(8.dp)),
                    scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
                    colors = ClickableSurfaceDefaults.colors(
                        containerColor = Color.Transparent, focusedContainerColor = Color(0x26FFFFFF),
                        contentColor = Color.White, focusedContentColor = Color.White,
                    ),
                ) {
                    Row(Modifier.padding(10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        AsyncImage(
                            model = c.avatarUrl, contentDescription = null,
                            modifier = Modifier.size(28.dp).clip(CircleShape).background(Parc.Surface),
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(listOfNotNull(c.author, c.published).joinToString(" · "), fontSize = 11.sp, color = Parc.TextSoft, maxLines = 1)
                            Text(c.text, fontSize = 13.sp, lineHeight = 17.sp)
                            val extra = listOfNotNull(c.likes?.takeIf { it.isNotBlank() && it != "0" }?.let { "👍 $it" },
                                c.replies?.takeIf { it.isNotBlank() && it != "0" }?.let { "$it replies · OK to open" })
                            if (extra.isNotEmpty()) Text(extra.joinToString("   "), fontSize = 11.sp, color = PlayerAccent)
                        }
                    }
                }
            }
            if (next != null) {
                item {
                    Option(if (loading) "Loading…" else "Load more comments", null) {
                        val k = next ?: return@Option
                        loading = true
                        scope.launch {
                            val page = runCatching { com.parctube.app.data.YouTubeRepository.comments(k) }.getOrNull()
                            loading = false
                            if (page != null) { comments.addAll(page.comments); next = page.nextKey } else next = null
                        }
                    }
                }
            }
        }
    }
}

/** The user's playlists with a mark on the ones holding this video; OK toggles. Plus "New playlist". */
@Composable
private fun PlaylistChooser(controller: PlayerController, firstModifier: Modifier) {
    var lists by remember { mutableStateOf<List<com.parctube.app.data.YouTubeRepository.PlaylistChoice>?>(null) }
    LaunchedEffect(Unit) { lists = controller.playlists() }
    var naming by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    val nameFocus = remember { FocusRequester() }
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        val current = lists
        when {
            current == null -> Text("Loading your playlists…", fontSize = 13.sp, color = Parc.TextMuted, modifier = firstModifier.focusable())
            current.isEmpty() -> Text("No playlists (sign in to save videos).", fontSize = 13.sp, color = Parc.TextMuted, modifier = firstModifier.focusable())
            else -> current.forEachIndexed { i, p ->
                Option(p.title, if (p.contains) "✓ saved" else "${p.size} videos", if (i == 0) firstModifier else Modifier, selected = p.contains) {
                    controller.setInPlaylist(p, !p.contains)
                    lists = current.map { if (it.id == p.id) it.copy(contains = !p.contains) else it }
                }
            }
        }
        if (current != null) {
            if (!naming) {
                Option("New playlist…", null) { naming = true }
            } else {
                LaunchedEffect(Unit) { delay(50); runCatching { nameFocus.requestFocus() } }
                androidx.compose.foundation.text.BasicTextField(
                    value = name,
                    onValueChange = { name = it },
                    singleLine = true,
                    textStyle = androidx.compose.ui.text.TextStyle(color = Color.White, fontSize = 15.sp),
                    cursorBrush = androidx.compose.ui.graphics.SolidColor(Color.White),
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Done),
                    keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = {
                        if (name.isNotBlank()) { controller.createPlaylist(name.trim()); naming = false; lists = null }
                    }),
                    modifier = Modifier.fillMaxWidth().focusRequester(nameFocus)
                        .background(Color(0x33FFFFFF), RoundedCornerShape(8.dp)).padding(12.dp),
                    decorationBox = { inner ->
                        Box { if (name.isEmpty()) Text("Playlist name, then Done", color = Parc.TextMuted, fontSize = 15.sp); inner() }
                    },
                )
            }
        }
    }
    // Reload after creating one.
    LaunchedEffect(lists) { if (lists == null) { delay(1_500); lists = controller.playlists() } }
}

/** Read-only live chat beside the video; it doesn't take focus, so the remote keeps controlling playback. */
@Composable
private fun LiveChatOverlay(key: String, modifier: Modifier) {
    val messages = remember { mutableStateListOf<com.parctube.app.data.YouTubeRepository.ChatMessage>() }
    var status by remember { mutableStateOf("Connecting to live chat…") }
    LaunchedEffect(key) {
        messages.clear()
        runCatching {
            com.parctube.app.data.YouTubeRepository.liveChat(key).collect { m ->
                status = ""
                messages.add(m)
                while (messages.size > 40) messages.removeAt(0)
            }
        }.onFailure { status = "Live chat isn't available." }
    }
    val state = rememberLazyListState()
    LaunchedEffect(messages.size) { if (messages.isNotEmpty()) state.scrollToItem(messages.lastIndex) }
    Column(
        modifier.width(320.dp).fillMaxHeight().background(Color(0xB3000000), RoundedCornerShape(12.dp)).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text("Live chat", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
        if (status.isNotEmpty()) Text(status, fontSize = 12.sp, color = Parc.TextMuted)
        LazyColumn(state = state, verticalArrangement = Arrangement.spacedBy(6.dp), userScrollEnabled = false) {
            itemsIndexed(messages, key = { i, m -> "$i:${m.id}" }) { _, m ->
                Text(
                    androidx.compose.ui.text.buildAnnotatedString {
                        pushStyle(androidx.compose.ui.text.SpanStyle(color = PlayerAccent, fontWeight = FontWeight.SemiBold))
                        append(m.author); pop(); append("  "); append(m.text)
                    },
                    fontSize = 12.sp, color = Color.White, lineHeight = 15.sp,
                )
            }
        }
    }
}

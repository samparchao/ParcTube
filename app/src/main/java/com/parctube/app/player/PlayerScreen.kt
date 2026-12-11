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
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Side panels. [parent] is where Back goes: sub-menus of "More" return to it. */
private enum class Panel(val title: String, val parent: Panel? = null) {
    More("Player options"),
    Speed("Speed"), Format("Video format"), Captions("Captions"), Chapters("Chapters"),
    Sleep("Sleep timer"), Queue("Queue & up next"),
    Audio("Audio track", More), MoreSpeed("Speed", More), MoreFormat("Video format", More),
    MoreCaptions("Captions", More), MoreSleep("Sleep timer", More), MoreQueue("Queue & up next", More),
}

/** The bottom control row, left to right. */
private enum class Control { Play, Previous, Next, Like, Subscribe, Channel, Format, Speed, Captions, Chapters, Skip, Sleep, Queue, More }

/** Tunables; the emulator tests lengthen the auto-hide because screenshots there take seconds. */
object PlayerTuning {
    var osdTimeoutMs = 5_000L
}

private val PlayerAccent = Color(0xFFB98CFF)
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
fun PlayerScreen(video: Video, onExit: () -> Unit, onOpenChannel: (String, String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val controller = remember { PlayerController(context, scope) }
    DisposableEffect(Unit) { onDispose { controller.release() } }
    LaunchedEffect(video.id) { controller.play(video) }

    val ui by controller.ui.collectAsState()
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
                    AndroidKeyEvent.KEYCODE_MENU -> {
                        osd = true
                        if (panel == Panel.More) panel = null else open(Panel.More, Control.More)
                        return@onPreviewKeyEvent true
                    }
                }
                if (!osd && panel == null && ui.error == null) {
                    when (e.key) {
                        Key.DirectionLeft -> { osd = true; focusSeekBar = true; seekStep(-10_000, repeat); true }
                        Key.DirectionRight -> { osd = true; focusSeekBar = true; seekStep(10_000, repeat); true }
                        Key.DirectionCenter, Key.Enter, Key.NumPadEnter, Key.DirectionUp -> { osd = true; true }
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
            modifier = Modifier.fillMaxSize(),
        )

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
                        Control.More -> open(Panel.More, c)
                    }
                },
                onRelated = { relatedOpen = it },
                onPlay = { v -> relatedOpen = false; returnTo = Control.Play; controller.play(v) },
            )
        }

        panel?.let { p ->
            SidePanel(p, ui, controller, onPanel = { panel = it }, modifier = Modifier.align(Alignment.CenterEnd))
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
            val meta = listOfNotNull(video.channel.ifBlank { null }, ui.viewCount, ui.publishedDate).joinToString(" · ")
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
    Control.More -> "More options (audio, loudness…)"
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
private fun SidePanel(panel: Panel, ui: PlayerUi, controller: PlayerController, onPanel: (Panel?) -> Unit, modifier: Modifier) {
    val first = remember(panel) { FocusRequester() }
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
        LazyColumn(verticalArrangement = Arrangement.spacedBy(2.dp), contentPadding = PaddingValues(vertical = 4.dp)) {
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
                    val m = mod(last = true)
                    item { Option("Video format", ui.formatLabel, m) { onPanel(Panel.MoreFormat) } }
                    item { Option("Audio track", null) { onPanel(Panel.Audio) } }
                    item { Option("Speed", "${fmtSpeed(ui.speed)}×") { onPanel(Panel.MoreSpeed) } }
                    item { Option("Captions", null) { onPanel(Panel.MoreCaptions) } }
                    item { Option("Skip sponsors", if (ui.skipEnabled) "On" else "Off") { controller.setSkipEnabled(!ui.skipEnabled) } }
                    item {
                        Option("Normalize loudness", if (settings.normalizeLoudness) "On" else "Off") {
                            Settings.update { it.copy(normalizeLoudness = !it.normalizeLoudness) }
                        }
                    }
                    item {
                        Option("Adaptive quality", if (settings.adaptiveQuality) "On" else "Off · fixed format") {
                            Settings.update { it.copy(adaptiveQuality = !it.adaptiveQuality) }
                        }
                    }
                    item { Option("Sleep timer", null) { onPanel(Panel.MoreSleep) } }
                    item { Option("Queue & up next", "${queue.size} queued") { onPanel(Panel.MoreQueue) } }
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

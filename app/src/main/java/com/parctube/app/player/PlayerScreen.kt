package com.parctube.app.player

import android.view.KeyEvent as AndroidKeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.FilterChip
import androidx.tv.material3.ListItem
import androidx.tv.material3.ListItemDefaults
import androidx.tv.material3.MaterialTheme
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

private enum class Panel(val title: String) {
    Quick("Quick settings"), Speed("Speed"), Quality("Quality"), Captions("Captions"),
    Chapters("Chapters"), Sleep("Sleep timer"), Queue("Queue & up next"),
}

private val PlayerAccent = Color(0xFFB98CFF)
private val SPEEDS = listOf(0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f, 2.5f, 3f)

/**
 * Player B: rich on-screen display with seek preview, chapters, SponsorBlock segments,
 * quick toggles and a queue panel.
 *
 * Remote: OK shows the controls. Left/Right seek 10 s (hold to go faster). Play/Pause and
 * Rewind/Fast-forward work any time. Menu opens Quick settings. Back hides, then exits.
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
    var seekMs by remember { mutableStateOf<Long?>(null) }
    var lastInput by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var focusSeekBar by remember { mutableStateOf(false) }

    val root = remember { FocusRequester() }
    val playButton = remember { FocusRequester() }
    val seekBar = remember { FocusRequester() }
    val retryButton = remember { FocusRequester() }

    if (ui.finished) LaunchedEffect(Unit) { onExit() }

    // Auto-hide the controls while playing.
    LaunchedEffect(lastInput, osd, panel, ui.isPlaying, seekMs) {
        if (osd && panel == null && ui.isPlaying && seekMs == null) {
            delay(5_000)
            osd = false
        }
    }
    // Commit a scrub shortly after the last key press.
    LaunchedEffect(seekMs) {
        val target = seekMs ?: return@LaunchedEffect
        delay(900)
        controller.seekTo(target)
        seekMs = null
    }
    LaunchedEffect(osd, panel, ui.error) {
        delay(50)
        runCatching {
            when {
                ui.error != null -> retryButton.requestFocus()
                panel != null -> Unit
                osd && focusSeekBar -> seekBar.requestFocus()
                osd -> playButton.requestFocus()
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

    fun back() {
        when {
            panel != null -> panel = null
            osd && ui.error == null -> osd = false
            else -> onExit()
        }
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
                // Back is handled here rather than only through BackHandler: with a control
                // focused, Compose used the first press to drop focus, stranding the remote.
                if (e.key == Key.Back || e.key == Key.Escape) {
                    if (e.type == KeyEventType.KeyUp) back()
                    lastInput = System.currentTimeMillis()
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
                    AndroidKeyEvent.KEYCODE_MENU -> { osd = true; panel = if (panel == Panel.Quick) null else Panel.Quick; return@onPreviewKeyEvent true }
                }
                if (!osd && panel == null && ui.error == null) {
                    when (e.key) {
                        Key.DirectionLeft -> { osd = true; focusSeekBar = true; seekStep(-10_000, repeat); true }
                        Key.DirectionRight -> { osd = true; focusSeekBar = true; seekStep(10_000, repeat); true }
                        Key.DirectionCenter, Key.Enter, Key.DirectionUp, Key.DirectionDown, Key.NumPadEnter -> { osd = true; true }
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
            Text("Loading…", color = Color.White, modifier = Modifier.align(Alignment.Center))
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
                playButton = playButton,
                seekBar = seekBar,
                onSeekKey = { delta, repeat -> lastInput = System.currentTimeMillis(); seekStep(delta, repeat) },
                onSeekCommit = { seekMs?.let { controller.seekTo(it) }; seekMs = null },
                onTogglePlay = controller::togglePlay,
                onPanel = { panel = it },
                onToggleSkip = { controller.setSkipEnabled(!ui.skipEnabled) },
                onChannel = { ui.video?.channelId?.let { id -> onOpenChannel(id, ui.video?.channel.orEmpty()) } },
            )
        }

        panel?.let { p ->
            SidePanel(p, ui, controller, onPanel = { panel = it }, modifier = Modifier.align(Alignment.CenterEnd))
        }
    }
}

@Composable
private fun Osd(
    ui: PlayerUi,
    seekMs: Long?,
    panelOpen: Boolean,
    playButton: FocusRequester,
    seekBar: FocusRequester,
    onSeekKey: (Long, Int) -> Unit,
    onSeekCommit: () -> Unit,
    onTogglePlay: () -> Unit,
    onPanel: (Panel) -> Unit,
    onToggleSkip: () -> Unit,
    onChannel: () -> Unit,
) {
    val video = ui.video ?: return
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxWidth().height(110.dp).background(Brush.verticalGradient(listOf(Color(0x99000000), Color.Transparent))))
        Box(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(300.dp)
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xE6000000)))),
        )
        Column(Modifier.align(Alignment.TopEnd).padding(top = 20.dp, end = 32.dp), horizontalAlignment = Alignment.End) {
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
            Modifier.align(Alignment.BottomStart).fillMaxWidth()
                .padding(start = 32.dp, end = if (panelOpen) 332.dp else 32.dp, bottom = 22.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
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
            val meta = listOfNotNull(video.channel.ifBlank { null }, ui.viewCount, ui.currentChapter?.title).joinToString(" · ")
            Text(meta, fontSize = 12.sp, color = Parc.TextSoft, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(video.title, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                val time = if (seekMs != null) "${formatDuration(ui.positionMs)} → ${formatDuration(seekMs)}"
                else "${formatDuration(ui.positionMs)} / ${formatDuration(ui.durationMs)}"
                Text(time, fontSize = 12.sp, color = Color.White)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (ui.segments.any { it.category == "sponsor" }) Text("Sponsor", fontSize = 12.sp, color = SponsorColor)
                    if (ui.segments.any { it.category == "selfpromo" }) Text("Self-promo", fontSize = 12.sp, color = PromoColor)
                    Text("-" + formatDuration(((ui.durationMs - ui.positionMs) / ui.speed).toLong().coerceAtLeast(0)), fontSize = 12.sp, color = Parc.TextSoft)
                }
            }
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(vertical = 4.dp)) {
                item {
                    Button(
                        onClick = onTogglePlay,
                        modifier = Modifier.focusRequester(playButton),
                        contentPadding = ButtonDefaults.ButtonWithIconContentPadding,
                    ) { Text(if (ui.isPlaying) "Pause" else "Play") }
                }
                item { Chip("${fmtSpeed(ui.speed)}×") { onPanel(Panel.Speed) } }
                item { Chip("Quality") { onPanel(Panel.Quality) } }
                item { Chip("Captions") { onPanel(Panel.Captions) } }
                if (ui.chapters.isNotEmpty()) item { Chip("Chapters") { onPanel(Panel.Chapters) } }
                item { Chip(if (ui.skipEnabled) "Skip segments: Auto" else "Skip segments: Off", selected = ui.skipEnabled, onClick = onToggleSkip) }
                item { Chip("Sleep") { onPanel(Panel.Sleep) } }
                item { Chip("Queue") { onPanel(Panel.Queue) } }
                if (video.channelId != null) item { Chip("Channel", onClick = onChannel) }
            }
        }
    }
}

@Composable
private fun Chip(label: String, selected: Boolean = false, onClick: () -> Unit) {
    FilterChip(selected = selected, onClick = onClick) { Text(label, fontSize = 13.sp) }
}

private fun fmtSpeed(s: Float) = if (s % 1f == 0f) s.toInt().toString() else s.toString()

@Composable
private fun SidePanel(panel: Panel, ui: PlayerUi, controller: PlayerController, onPanel: (Panel?) -> Unit, modifier: Modifier) {
    val first = remember(panel) { FocusRequester() }
    LaunchedEffect(panel) { delay(50); runCatching { first.requestFocus() } }
    val queue by PlaybackQueue.items.collectAsState()
    val settings by Settings.values.collectAsState()

    Column(
        modifier.fillMaxHeight().width(300.dp).background(Color(0xF00A0B0E)).padding(horizontal = 16.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(panel.title, style = MaterialTheme.typography.titleMedium)
        LazyColumn(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            var firstUsed = false
            fun mod(): Modifier = if (!firstUsed) { firstUsed = true; Modifier.focusRequester(first) } else Modifier
            when (panel) {
                Panel.Quick -> {
                    val m1 = mod()
                    item { Option("Speed", "${fmtSpeed(ui.speed)}×", m1) { onPanel(Panel.Speed) } }
                    item { Option("Quality", null) { onPanel(Panel.Quality) } }
                    item { Option("Captions", null) { onPanel(Panel.Captions) } }
                    item { Option("Skip segments", if (ui.skipEnabled) "Auto" else "Off") { controller.setSkipEnabled(!ui.skipEnabled) } }
                    item {
                        Option("Normalize loudness", if (settings.normalizeLoudness) "On" else "Off") {
                            Settings.update { it.copy(normalizeLoudness = !it.normalizeLoudness) }
                        }
                    }
                    item { Option("Sleep timer", null) { onPanel(Panel.Sleep) } }
                    item { Option("Queue & up next", "${queue.size} queued") { onPanel(Panel.Queue) } }
                }
                Panel.Speed -> {
                    SPEEDS.forEach { s ->
                        val m = mod()
                        item { Option("${fmtSpeed(s)}×", null, m, selected = s == ui.speed) { controller.setSpeed(s); onPanel(null) } }
                    }
                    if (ui.video?.channelId != null && settings.rememberChannelSpeed) {
                        item { Text("Saved for ${ui.video.channel.ifBlank { "this channel" }}", fontSize = 12.sp, color = Parc.TextMuted) }
                    }
                }
                Panel.Quality -> controller.qualityOptions().forEach { o ->
                    val m = mod()
                    item { Option(o.label, null, m, selected = o.selected) { o.select(); onPanel(null) } }
                }
                Panel.Captions -> controller.captionOptions().forEach { o ->
                    val m = mod()
                    item { Option(o.label, null, m, selected = o.selected) { o.select(); onPanel(null) } }
                }
                Panel.Chapters -> ui.chapters.forEach { c ->
                    val m = mod()
                    item {
                        Option(c.title, formatDuration(c.startMs), m, selected = c == ui.currentChapter) { controller.seekTo(c.startMs); onPanel(null) }
                    }
                }
                Panel.Sleep -> {
                    val m = mod()
                    item { Option("Off", null, m, selected = ui.sleepAtMs == null && !ui.sleepAfterVideo) { controller.setSleep(null); onPanel(null) } }
                    item { Option("End of this video", null, selected = ui.sleepAfterVideo) { controller.setSleep(null, afterVideo = true); onPanel(null) } }
                    listOf(15, 30, 45, 60, 90).forEach { min ->
                        item { Option("$min minutes", null) { controller.setSleep(min); onPanel(null) } }
                    }
                }
                Panel.Queue -> {
                    if (queue.isEmpty()) item { Text("Long-press OK on any video to queue it.", fontSize = 12.sp, color = Parc.TextMuted) }
                    queue.forEach { v ->
                        val m = mod()
                        item { QueueRow(v, "Queued", m) { PlaybackQueue.remove(v); controller.play(v); onPanel(null) } }
                    }
                    if (queue.isNotEmpty()) item { Option("Clear queue", null) { PlaybackQueue.clear() } }
                    if (ui.upNext.isNotEmpty()) item { Text("UP NEXT", fontSize = 11.sp, color = PlayerAccent, modifier = Modifier.padding(top = 8.dp)) }
                    ui.upNext.forEach { v ->
                        val m = mod()
                        item { QueueRow(v, v.channel, m) { controller.play(v); onPanel(null) } }
                    }
                }
            }
        }
    }
}

@Composable
private fun Option(title: String, value: String?, modifier: Modifier = Modifier, selected: Boolean = false, onClick: () -> Unit) {
    ListItem(
        selected = selected,
        onClick = onClick,
        modifier = modifier,
        colors = ListItemDefaults.colors(
            focusedContainerColor = Parc.SurfaceHigh, focusedContentColor = Color.White,
            selectedContainerColor = Color(0x33B98CFF), selectedContentColor = Color.White,
        ),
        headlineContent = { Text(title, fontSize = 14.sp) },
        trailingContent = value?.let { { Text(it, fontSize = 12.sp, color = Parc.TextSoft) } },
    )
}

@Composable
private fun QueueRow(v: Video, sub: String, modifier: Modifier, onClick: () -> Unit) {
    ListItem(
        selected = false,
        onClick = onClick,
        modifier = modifier,
        colors = ListItemDefaults.colors(focusedContainerColor = Parc.SurfaceHigh, focusedContentColor = Color.White),
        leadingContent = {
            AsyncImage(
                model = v.thumbnailUrl,
                contentDescription = null,
                modifier = Modifier.width(80.dp).height(45.dp).background(Parc.Surface, RoundedCornerShape(6.dp)),
            )
        },
        headlineContent = { Text(v.title, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        supportingContent = { Text(sub, fontSize = 11.sp, color = Parc.TextMuted, maxLines = 1) },
    )
}

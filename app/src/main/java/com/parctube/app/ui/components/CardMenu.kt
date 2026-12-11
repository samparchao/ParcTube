package com.parctube.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.tv.material3.ListItem
import androidx.tv.material3.ListItemDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.parctube.app.data.Channel
import com.parctube.app.data.ItemKind
import com.parctube.app.data.PlaybackQueue
import com.parctube.app.data.Settings
import com.parctube.app.data.Video
import com.parctube.app.data.YouTubeRepository
import com.parctube.app.ui.theme.Parc
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * What long-press OK on a card opens, like SmartTube's card menu: queue, not interested, mark
 * as watched, open the channel, and channel groups.
 */
object CardMenu {
    private val _item = MutableStateFlow<Video?>(null)
    val item = _item.asStateFlow()

    /** Videos marked "Not interested" this session: their cards are dimmed. */
    private val _hidden = MutableStateFlow<Set<String>>(emptySet())
    val hidden = _hidden.asStateFlow()

    /** Message shown on the card's row after an action, e.g. "Marked as watched". */
    private val _notice = MutableStateFlow<String?>(null)
    val notice = _notice.asStateFlow()

    fun open(video: Video) { _item.value = video }
    fun close() { _item.value = null }
    internal fun hide(id: String) { _hidden.value = _hidden.value + id }
    internal fun say(text: String) { _notice.value = text }
    fun clearNotice() { _notice.value = null }
}

@Composable
fun CardMenuHost(onOpenChannel: (String, String) -> Unit) {
    val video by CardMenu.item.collectAsState()
    val notice by CardMenu.notice.collectAsState()
    notice?.let { text ->
        LaunchedEffect(text) { delay(2_500); CardMenu.clearNotice() }
        Box(Modifier.fillMaxWidth().padding(top = 20.dp), contentAlignment = androidx.compose.ui.Alignment.TopCenter) {
            Text(text, color = Color.White, modifier = Modifier.background(Color(0xE6121418), RoundedCornerShape(20.dp)).padding(horizontal = 18.dp, vertical = 8.dp))
        }
    }
    val v = video ?: return
    Dialog(onDismissRequest = CardMenu::close) { MenuContent(v, onOpenChannel) }
}

@Composable
private fun MenuContent(v: Video, onOpenChannel: (String, String) -> Unit) {
    val scope = rememberCoroutineScope()
    val queue by PlaybackQueue.items.collectAsState()
    val settings by Settings.values.collectAsState()
    var page by remember { mutableStateOf("main") }
    var newName by remember { mutableStateOf("") }
    val first = remember(page) { FocusRequester() }
    LaunchedEffect(page) { delay(60); runCatching { first.requestFocus() } }

    // The channel this card belongs to (or is).
    val channel = when (v.kind) {
        ItemKind.Channel -> Channel(v.id, v.title, v.thumbnailUrl)
        else -> v.channelId?.let { Channel(it, v.channel, null) }
    }

    fun done(message: String? = null) {
        CardMenu.close()
        message?.let(CardMenu::say)
    }

    Column(
        Modifier.width(420.dp).background(Color(0xFF15171C), RoundedCornerShape(16.dp)).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(v.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        LazyColumn(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            var firstUsed = false
            fun m(): Modifier = if (!firstUsed) { firstUsed = true; Modifier.focusRequester(first) } else Modifier
            when (page) {
                "main" -> {
                    if (v.kind == ItemKind.Video) {
                        val queued = queue.any { it.id == v.id }
                        val mq = m()
                        item {
                            MenuRow(if (queued) "Remove from queue" else "Add to queue", mq) {
                                if (queued) PlaybackQueue.remove(v) else PlaybackQueue.add(v)
                                done(if (queued) "Removed from queue" else "Added to queue")
                            }
                        }
                        item {
                            MenuRow("Not interested") {
                                scope.launch {
                                    val ok = runCatching { YouTubeRepository.notInterested(v) }.getOrDefault(false)
                                    if (ok) CardMenu.hide(v.id)
                                    done(if (ok) "You won't see this recommendation again" else "YouTube doesn't offer that for this video")
                                }
                            }
                        }
                        if (v.durationMs > 0) item {
                            MenuRow("Mark as watched") {
                                scope.launch {
                                    runCatching { YouTubeRepository.markWatched(v) }
                                    done("Marked as watched")
                                }
                            }
                        }
                    }
                    if (channel != null) {
                        if (v.kind != ItemKind.Channel) {
                            val mc = m()
                            item { MenuRow("Open channel: ${channel.name}".trim(), mc) { done(); onOpenChannel(channel.id, channel.name) } }
                        }
                        val mg = m()
                        item { MenuRow("Add channel to a group…", mg) { page = "groups" } }
                    }
                    val mx = m()
                    item { MenuRow("Close", mx) { done() } }
                }
                "groups" -> {
                    val c = channel!!
                    settings.channelGroups.forEach { g ->
                        val inGroup = g.channels.any { it.id == c.id }
                        val mg = m()
                        item {
                            MenuRow(g.name, mg, if (inGroup) "✓ in group" else "${g.channels.size} channels") {
                                Settings.toggleChannelInGroup(g.name, c)
                                done(if (inGroup) "Removed from ${g.name}" else "Added to ${g.name}")
                            }
                        }
                    }
                    val mn = m()
                    item {
                        BasicTextField(
                            value = newName,
                            onValueChange = { newName = it },
                            singleLine = true,
                            textStyle = TextStyle(color = Color.White, fontSize = 15.sp),
                            cursorBrush = SolidColor(Color.White),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(onDone = {
                                val name = newName.trim()
                                if (name.isNotEmpty()) { Settings.toggleChannelInGroup(name, c); done("Created group $name") }
                            }),
                            modifier = mn.fillMaxWidth().background(Color(0x33FFFFFF), RoundedCornerShape(8.dp)).padding(12.dp),
                            decorationBox = { inner ->
                                Box { if (newName.isEmpty()) Text("New group name, then Done", color = Parc.TextMuted, fontSize = 15.sp); inner() }
                            },
                        )
                    }
                    item { Text("Groups show as rows on Home.", fontSize = 11.sp, color = Parc.TextMuted, modifier = Modifier.padding(start = 8.dp, top = 4.dp)) }
                }
            }
        }
    }
}

@Composable
private fun MenuRow(title: String, modifier: Modifier = Modifier, value: String? = null, onClick: () -> Unit) {
    ListItem(
        selected = false,
        onClick = onClick,
        modifier = modifier,
        scale = ListItemDefaults.scale(focusedScale = 1f),
        colors = ListItemDefaults.colors(focusedContainerColor = Color.White, focusedContentColor = Color.Black),
        headlineContent = { Text(title, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        trailingContent = value?.let { { Text(it, fontSize = 12.sp) } },
    )
}

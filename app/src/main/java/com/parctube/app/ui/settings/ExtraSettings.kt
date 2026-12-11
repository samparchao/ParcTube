package com.parctube.app.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Button
import androidx.tv.material3.ListItem
import androidx.tv.material3.ListItemDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.parctube.app.data.Settings
import com.parctube.app.remote.RemoteControl
import com.parctube.app.ui.components.RequestInitialFocus
import com.parctube.app.ui.theme.Parc
import kotlinx.coroutines.launch

/** Remote buttons: OK cycles each button through the actions it can have in the player. */
@Composable
fun KeyMapScreen() {
    val v by Settings.values.collectAsState()
    val first = remember { FocusRequester() }
    LazyColumn(
        Modifier.fillMaxSize().background(Parc.Background),
        contentPadding = PaddingValues(horizontal = 32.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        item { Text("Remote buttons", style = MaterialTheme.typography.headlineSmall) }
        item {
            Text(
                "What each button does while a video plays. Press OK to change. Fire TV remotes have Menu and OK; " +
                    "colour and channel keys are on many TV remotes.",
                color = Parc.TextSoft, modifier = Modifier.padding(top = 6.dp, bottom = 12.dp),
            )
        }
        Settings.KEYS.forEachIndexed { i, (key, label) ->
            item {
                val action = v.keyMap[key] ?: "none"
                val actionLabel = Settings.KEY_ACTIONS.firstOrNull { it.first == action }?.second ?: action
                ListItem(
                    selected = false,
                    onClick = {
                        val idx = Settings.KEY_ACTIONS.indexOfFirst { it.first == action }
                        val next = Settings.KEY_ACTIONS[(idx + 1).mod(Settings.KEY_ACTIONS.size)].first
                        Settings.update { it.copy(keyMap = it.keyMap + (key to next)) }
                    },
                    modifier = if (i == 0) Modifier.focusRequester(first) else Modifier,
                    colors = ListItemDefaults.colors(focusedContainerColor = Parc.SurfaceHigh, focusedContentColor = Parc.Text),
                    headlineContent = { Text(label) },
                    trailingContent = { Text(actionLabel, color = Parc.Accent) },
                )
            }
        }
        item {
            ListItem(
                selected = false,
                onClick = { Settings.update { it.copy(keyMap = Settings.DEFAULT_KEYS) } },
                colors = ListItemDefaults.colors(focusedContainerColor = Parc.SurfaceHigh, focusedContentColor = Parc.Text),
                headlineContent = { Text("Reset to defaults") },
                modifier = Modifier.padding(top = 12.dp),
            )
        }
    }
    RequestInitialFocus(first, true)
}

/** Shows the code to type in the YouTube app on a phone (Settings ▸ Watch on TV ▸ Enter TV code). */
@Composable
fun LinkTvScreen() {
    val scope = rememberCoroutineScope()
    var code by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf(false) }
    val connected by RemoteControl.connected.collectAsState()
    val button = remember { FocusRequester() }
    suspend fun load() {
        failed = false
        code = null
        RemoteControl.start()
        val c = RemoteControl.pairingCode()
        if (c == null) failed = true else code = c
    }
    LaunchedEffect(Unit) { load() }
    RequestInitialFocus(button, true)
    Box(Modifier.fillMaxSize().background(Parc.Background), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text("Link with TV code", style = MaterialTheme.typography.headlineSmall)
            Text(
                "On your phone, open YouTube ▸ Settings ▸ Watch on TV ▸ Enter TV code, and type:",
                color = Parc.TextSoft,
            )
            val shown = code?.filter { it.isLetterOrDigit() }?.chunked(3)?.joinToString(" ") ?: if (failed) "Couldn't get a code" else "…"
            Text(
                shown,
                fontSize = if (code != null) 48.sp else 24.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier.background(Parc.Surface, RoundedCornerShape(16.dp)).padding(horizontal = 32.dp, vertical = 14.dp),
            )
            Text(
                connected?.let { "Connected: $it. Videos you cast from the phone play here." }
                    ?: "Then tap the cast icon in the YouTube app and pick ParcTube.",
                color = if (connected != null) Parc.Accent else Parc.TextMuted,
            )
            Button(onClick = { scope.launch { load() } }, modifier = Modifier.focusRequester(button)) { Text("New code") }
        }
    }
}

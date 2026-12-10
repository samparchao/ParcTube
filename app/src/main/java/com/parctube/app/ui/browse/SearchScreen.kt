package com.parctube.app.ui.browse

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import com.parctube.app.data.Settings
import com.parctube.app.ui.home.cleaned
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.FilterChip
import androidx.tv.material3.Text
import com.parctube.app.data.Shelf
import com.parctube.app.data.Video
import com.parctube.app.data.YouTubeRepository
import com.parctube.app.ui.components.EmptyState
import com.parctube.app.ui.components.ShelfRow
import com.parctube.app.ui.theme.Parc
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.catch

@Composable
fun SearchScreen(onOpen: (Video) -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    var query by rememberSaveable { mutableStateOf("") }
    var suggestions by remember { mutableStateOf(emptyList<String>()) }
    var results by remember { mutableStateOf<List<Shelf>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var fieldFocused by remember { mutableStateOf(false) }
    val field = remember { FocusRequester() }
    val firstResult = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val hideShorts = Settings.current.hideShorts

    LaunchedEffect(Unit) { if (query.isEmpty()) runCatching { field.requestFocus() } }
    LaunchedEffect(text) {
        if (text.isBlank()) { suggestions = emptyList(); return@LaunchedEffect }
        delay(250)
        suggestions = runCatching { YouTubeRepository.searchSuggestions(text) }.getOrDefault(emptyList()).take(8)
    }
    LaunchedEffect(query) {
        if (query.isBlank()) return@LaunchedEffect
        results = null
        error = null
        YouTubeRepository.search(query)
            .catch { error = it.message ?: it.javaClass.simpleName }
            .collect { shelves ->
                val first = results.isNullOrEmpty()
                results = shelves.mapNotNull { it.cleaned(hideShorts) }
                // Jump to the results once they arrive, so the remote doesn't need to leave the field.
                if (first && !results.isNullOrEmpty()) { delay(100); runCatching { firstResult.requestFocus() } }
            }
    }

    LazyColumn(
        Modifier.fillMaxSize().background(Parc.Background),
        contentPadding = PaddingValues(top = 24.dp, bottom = 48.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        item {
            Column(Modifier.padding(horizontal = 32.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                BasicTextField(
                    value = text,
                    onValueChange = { text = it },
                    singleLine = true,
                    textStyle = TextStyle(color = Parc.Text, fontSize = 22.sp),
                    cursorBrush = SolidColor(Parc.Accent),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { query = text.trim() }),
                    modifier = Modifier
                        .width(720.dp)
                        .focusRequester(field)
                        // A single-line field otherwise swallows Up/Down, trapping the remote.
                        .onPreviewKeyEvent { e ->
                            if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                            when (e.key) {
                                Key.DirectionDown -> focusManager.moveFocus(FocusDirection.Down)
                                Key.DirectionUp -> focusManager.moveFocus(FocusDirection.Up)
                                else -> false
                            }
                        }
                        .onFocusChanged { fieldFocused = it.isFocused }
                        .background(Parc.Surface, RoundedCornerShape(24.dp))
                        .border(2.dp, if (fieldFocused) Parc.Accent else Parc.Surface, RoundedCornerShape(24.dp))
                        .padding(horizontal = 24.dp, vertical = 12.dp),
                    decorationBox = { inner ->
                        if (text.isEmpty()) Text("Search YouTube", color = Parc.TextMuted, fontSize = 22.sp)
                        inner()
                    },
                )
                if (suggestions.isNotEmpty()) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(suggestions) { s ->
                            FilterChip(selected = false, onClick = { text = s; query = s }) { Text(s, color = Parc.Text) }
                        }
                    }
                }
            }
        }
        when {
            query.isBlank() -> item { Text("Press OK to type, then choose Search on the keyboard.", color = Parc.TextMuted, modifier = Modifier.padding(start = 32.dp)) }
            error != null -> item { EmptyState("Search failed: $error") }
            results == null -> item { Text("Searching…", color = Parc.TextMuted, modifier = Modifier.padding(start = 32.dp)) }
            results!!.isEmpty() -> item { Text("No results", color = Parc.TextMuted, modifier = Modifier.padding(start = 32.dp)) }
            else -> itemsIndexed(results!!, key = { i, s -> "$i-${s.title}" }) { i, shelf ->
                ShelfRow(
                    shelf.copy(title = shelf.title.ifBlank { "Results" }).also { it.source = shelf.source },
                    onOpen,
                    focusRequester = if (i == 0) firstResult else null,
                )
            }
        }
    }
}

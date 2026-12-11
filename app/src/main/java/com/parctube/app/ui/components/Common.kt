package com.parctube.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Button
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.parctube.app.data.Video
import com.parctube.app.ui.theme.Parc
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter

/**
 * Centered message with an optional button. The button takes focus, so the remote always has
 * somewhere to go and the sidebar collapses.
 */
@Composable
fun EmptyState(
    text: String,
    actionLabel: String? = null,
    onAction: () -> Unit = {},
    focusRequester: FocusRequester? = null,
) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(18.dp)) {
            Text(text, style = MaterialTheme.typography.bodyMedium, color = Parc.TextSoft, textAlign = TextAlign.Center)
            if (actionLabel != null) {
                Button(
                    onClick = onAction,
                    modifier = if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier,
                ) { Text(actionLabel) }
            }
        }
    }
}

/** 4-column grid of cards; calls [onNearEnd] when the user scrolls close to the end (paging). */
@Composable
fun VideoGrid(
    videos: List<Video>,
    onOpen: (Video) -> Unit,
    modifier: Modifier = Modifier,
    focusRequester: FocusRequester? = null,
    onNearEnd: (() -> Unit)? = null,
    columns: Int = 4,
    horizontalPadding: Dp = 32.dp,
    state: LazyGridState = rememberLazyGridState(),
) {
    if (onNearEnd != null) {
        LaunchedEffect(state, videos.size) {
            snapshotFlow { state.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }
                .distinctUntilChanged()
                .filter { it >= videos.size - columns * 2 }
                .collect { onNearEnd() }
        }
    }
    LazyVerticalGrid(
        columns = GridCells.Fixed(columns),
        state = state,
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = horizontalPadding, vertical = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(20.dp),
        verticalArrangement = Arrangement.spacedBy(28.dp),
    ) {
        itemsIndexed(videos, key = { i, v -> "$i:" + v.kind.name + v.id }) { index, v ->
            VideoCard(
                v,
                onClick = { onOpen(v) },
                width = Dp.Unspecified,
                modifier = if (index == 0 && focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier,
            )
        }
    }
}

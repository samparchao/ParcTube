package com.parctube.app.ui.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Vertical lists of shelves: the focused row always scrolls to the top of the list (leaving
 * [lead] for the shelf's title), so the remote moves through rows at a predictable spot instead
 * of the platform's pivot, which slid rows under the Home header.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PinnedRows(lead: Dp = 30.dp, content: @Composable () -> Unit) {
    val px = with(LocalDensity.current) { lead.toPx() }
    val spec = remember(px) {
        object : BringIntoViewSpec {
            override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float = offset - px
        }
    }
    CompositionLocalProvider(LocalBringIntoViewSpec provides spec, content = content)
}

/**
 * Horizontal rows and grids: scroll only as far as needed to keep the focused card fully on
 * screen with [margin] to spare (needed inside [PinnedRows], whose spec would otherwise apply).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MinimalScroll(margin: Dp = 32.dp, content: @Composable () -> Unit) {
    val px = with(LocalDensity.current) { margin.toPx() }
    val spec = remember(px) {
        object : BringIntoViewSpec {
            override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
                val end = offset + size
                return when {
                    offset < px || size > containerSize - 2 * px -> offset - px
                    end > containerSize - px -> end - (containerSize - px)
                    else -> 0f
                }
            }
        }
    }
    CompositionLocalProvider(LocalBringIntoViewSpec provides spec, content = content)
}

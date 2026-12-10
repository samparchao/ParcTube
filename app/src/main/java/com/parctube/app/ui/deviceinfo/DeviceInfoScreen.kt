package com.parctube.app.ui.deviceinfo

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ListItem
import androidx.tv.material3.ListItemDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.parctube.app.ui.theme.Parc

/** Debug screen: take a photo of it and send it over, it decides codec/quality defaults. */
@Composable
fun DeviceInfoScreen() {
    val context = LocalContext.current
    val sections = remember { DeviceInfo.collect(context) }
    LazyColumn(
        Modifier.fillMaxSize().background(Parc.Background),
        contentPadding = PaddingValues(horizontal = 48.dp, vertical = 32.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        item { Text("Device info", style = MaterialTheme.typography.headlineSmall) }
        sections.forEach { section ->
            item {
                Text(
                    section.title.uppercase(),
                    style = MaterialTheme.typography.labelSmall,
                    color = Parc.Accent,
                    modifier = Modifier.padding(top = 20.dp, bottom = 4.dp),
                )
            }
            items(section.rows) { (key, value) ->
                // Rows are focusable so the remote can scroll through long codec lists.
                ListItem(
                    selected = false,
                    onClick = {},
                    // Keep text readable when focused (default focus colour is near-white).
                    colors = ListItemDefaults.colors(
                        focusedContainerColor = Parc.SurfaceHigh,
                        focusedContentColor = Parc.Text,
                    ),
                    headlineContent = {
                        Row(Modifier.fillMaxWidth()) {
                            Text(key, color = Parc.TextSoft, modifier = Modifier.width(260.dp))
                            Text(value, style = MaterialTheme.typography.bodyMedium)
                        }
                    },
                )
            }
        }
    }
}

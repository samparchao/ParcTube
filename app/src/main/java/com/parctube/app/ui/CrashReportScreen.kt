package com.parctube.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Button
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.parctube.app.ui.theme.Parc

/** Shown on the launch after a crash: take a photo and send it over. */
@Composable
fun CrashReportScreen(report: String, onDismiss: () -> Unit) {
    Column(
        Modifier.fillMaxSize().background(Parc.Background).padding(horizontal = 48.dp, vertical = 32.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("ParcTube crashed last time", style = MaterialTheme.typography.headlineSmall)
        Text("Take a photo of this screen and send it over. Scroll with Down for the full trace.", color = Parc.TextSoft)
        Button(onClick = onDismiss) { Text("Dismiss and continue") }
        Text(
            report,
            fontFamily = FontFamily.Monospace,
            fontSize = 13.sp,
            lineHeight = 17.sp,
            color = Parc.Text,
            modifier = Modifier
                .weight(1f)
                .focusable()
                .verticalScroll(rememberScrollState()),
        )
    }
}
